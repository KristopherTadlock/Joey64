#!/usr/bin/env python3
"""Pinned aarch64 sysroot for the Linux host cross build (design 02 section 2).

Downloads the seed packages and their dependency closure from a dated Debian snapshot
(bullseye: glibc 2.31, the baseline), verifies each .deb against the sha256 in the snapshot's
Packages index, and unpacks them into build/sysroot-aarch64. The snapshot date is the pin;
JOEY64_DEBIAN_SNAPSHOT overrides it. JOEY64_SYSROOT_PACKAGES=<dir of .debs + SHA256SUMS>
unpacks a local set instead (offline mirror), checked the same way.
"""
import gzip, hashlib, io, os, re, subprocess, sys, tarfile, urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent.parent
OUT = Path(os.environ.get("JOEY64_SYSROOT", ROOT / "build/sysroot-aarch64"))
SNAPSHOT = os.environ.get("JOEY64_DEBIAN_SNAPSHOT", "20230601T000000Z")
BASE = f"https://snapshot.debian.org/archive/debian/{SNAPSHOT}"
SEEDS = ["libc6-dev", "linux-libc-dev", "libsdl2-dev", "libegl-dev", "libgles-dev",
         "zlib1g-dev", "libvulkan-dev",
         # The cross build is clang against this sysroot (a distro cross GCC searches its own
         # newer glibc headers/libraries first); static libstdc++/libgcc come from here, built
         # for the baseline glibc.
         "libstdc++-10-dev", "libgcc-10-dev"]
# Bullseye's Vulkan headers are 1.2; the host names VK_API_VERSION_1_3. Headers only (the
# loader is dlopen'ed), so Khronos's pinned release overlays the sysroot's, glibc untouched.
VK_HEADERS_VER = "1.3.280"
VK_HEADERS_SHA256 = "717b49c52dbd37c78cf2f7f0fc715292c42e74841219e6cca918cd293ad5dce4"
VK_HEADERS_URL = (f"https://github.com/KhronosGroup/Vulkan-Headers/archive/refs/tags/"
                  f"v{VK_HEADERS_VER}.tar.gz")

# Bullseye's SDL headers are 2.0.14, before SDL_SysWMinfo's kmsdrm member: the DRM present clock,
# panel rotation and connector name would be compiled out. The oldest SDL joey64 supports
# (REQUIREMENTS: 2.26) overlays them, so no newer call slips in either. Headers only: the link
# still sees Debian's library, and SDL_config.h stays Debian's (it names the arch's real config,
# which has KMSDRM; the release archive's is a placeholder).
SDL_HEADERS_VER = "2.26.5"
SDL_HEADERS_SHA256 = "ad8fea3da1be64c83c45b1d363a6b4ba8fd60f5bde3b23ec73855709ec5eabf7"
SDL_HEADERS_URL = (f"https://github.com/libsdl-org/SDL/releases/download/"
                   f"release-{SDL_HEADERS_VER}/SDL2-{SDL_HEADERS_VER}.tar.gz")

def fetch(url):
    req = urllib.request.Request(url, headers={"User-Agent": "joey64-make-sysroot"})
    with urllib.request.urlopen(req, timeout=120) as r:
        return r.read()

def parse_index(data):
    pkgs = {}
    for stanza in gzip.decompress(data).decode("utf-8", "replace").split("\n\n"):
        fields = {}
        key = None
        for line in stanza.splitlines():
            if line.startswith(" "):
                if key:
                    fields[key] += " " + line.strip()
            elif ": " in line:
                key, val = line.split(": ", 1)
                fields[key] = val
        if "Package" in fields:
            pkgs.setdefault(fields["Package"], fields)
    return pkgs

def deps_of(fields):
    out = []
    for field in ("Depends", "Pre-Depends"):
        for part in fields.get(field, "").split(","):
            part = part.strip()
            if not part:
                continue
            # First alternative, without version/arch qualifiers.
            name = part.split("|")[0].strip()
            name = re.sub(r"\(.*?\)", "", name).strip().split(":")[0].strip()
            if name:
                out.append(name)
    return out

def fix_symlinks():
    # Absolute symlinks in the sysroot (libpthread.so -> /lib/...) must point inside it for the
    # linker; left absolute they resolve on the build machine and the cross link picks the
    # static archive or nothing.
    for link in OUT.rglob("*"):
        if link.is_symlink():
            target = os.readlink(link)
            if target.startswith("/"):
                link.unlink()
                link.symlink_to(OUT / target.lstrip("/"))

def overlay_headers(cache, name, version, url, sha256, prefix, dest_dir, keep=lambda n: True):
    tarball = cache / f"{name}-{version}.tar.gz"
    cache.mkdir(parents=True, exist_ok=True)
    if not tarball.exists() or hashlib.sha256(tarball.read_bytes()).hexdigest() != sha256:
        print(f"fetch {name} {version}")
        tarball.write_bytes(fetch(url))
    got = hashlib.sha256(tarball.read_bytes()).hexdigest()
    if got != sha256:
        print(f"FAIL {name}: sha256 {got}, pinned {sha256}")
        return False
    with tarfile.open(tarball) as tf:
        for member in tf.getmembers():
            rel = member.name[len(prefix):]
            if member.isfile() and member.name.startswith(prefix) and keep(rel):
                dest = dest_dir / rel
                dest.parent.mkdir(parents=True, exist_ok=True)
                if dest.is_symlink():
                    dest.unlink()
                dest.write_bytes(tf.extractfile(member).read())
    return True

def overlay_all(cache):
    sdl = OUT / "usr/include/SDL2"
    if not overlay_headers(cache, "Vulkan-Headers", VK_HEADERS_VER, VK_HEADERS_URL,
                           VK_HEADERS_SHA256, f"Vulkan-Headers-{VK_HEADERS_VER}/include/",
                           OUT / "usr/include"):
        return False
    if not overlay_headers(cache, "SDL2", SDL_HEADERS_VER, SDL_HEADERS_URL, SDL_HEADERS_SHA256,
                           f"SDL2-{SDL_HEADERS_VER}/include/", sdl,
                           lambda n: n.endswith(".h") and not n.startswith("SDL_config")):
        return False
    configs = [p for p in (OUT / "usr/include").rglob("*SDL_config.h")]
    if not any(re.search(r"^#define SDL_VIDEO_DRIVER_KMSDRM\b", p.read_text(), re.M)
               for p in configs):
        print(f"FAIL SDL2: no SDL_VIDEO_DRIVER_KMSDRM in {[str(p) for p in configs]}")
        return False
    return True

def main():
    local = os.environ.get("JOEY64_SYSROOT_PACKAGES")
    OUT.mkdir(parents=True, exist_ok=True)
    if local:
        subprocess.run(["sha256sum", "-c", "SHA256SUMS"], cwd=local, check=True)
        for deb in sorted(Path(local).glob("*.deb")):
            subprocess.run(["dpkg-deb", "-x", str(deb), str(OUT)], check=True)
        fix_symlinks()
        if not overlay_all(Path(local)):
            return 1
        print(f"sysroot in {OUT} (local packages)")
        return 0
    print(f"snapshot {SNAPSHOT}: fetching arm64 Packages index")
    pkgs = parse_index(fetch(f"{BASE}/dists/bullseye/main/binary-arm64/Packages.gz"))
    # Virtual packages: map Provides to a real package.
    provides = {}
    for name, fields in pkgs.items():
        for virt in fields.get("Provides", "").split(","):
            virt = re.sub(r"\(.*?\)", "", virt).strip()
            if virt:
                provides.setdefault(virt, name)
    wanted, queue = {}, list(SEEDS)
    while queue:
        name = queue.pop()
        name = name if name in pkgs else provides.get(name)
        if not name or name in wanted:
            continue
        if name not in pkgs:
            print(f"warning: {name} not in snapshot index, skipped")
            continue
        wanted[name] = pkgs[name]
        queue.extend(deps_of(pkgs[name]))
    print(f"{len(wanted)} packages in the closure")
    cache = OUT.parent / "sysroot-debs"
    cache.mkdir(parents=True, exist_ok=True)
    for name in sorted(wanted):
        fields = wanted[name]
        deb = cache / Path(fields["Filename"]).name
        if not deb.exists() or hashlib.sha256(deb.read_bytes()).hexdigest() != fields["SHA256"]:
            print(f"fetch {name} {fields['Version']}")
            deb.write_bytes(fetch(f"{BASE}/{fields['Filename']}"))
        got = hashlib.sha256(deb.read_bytes()).hexdigest()
        if got != fields["SHA256"]:
            print(f"FAIL {name}: sha256 {got}, index says {fields['SHA256']}")
            return 1
        subprocess.run(["dpkg-deb", "-x", str(deb), str(OUT)], check=True)
    fix_symlinks()
    if not overlay_all(cache):
        return 1
    print(f"sysroot in {OUT}")
    return 0

if __name__ == "__main__":
    sys.exit(main())
