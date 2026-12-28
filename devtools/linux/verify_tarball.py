#!/usr/bin/env python3
"""Checks a built Linux release on an aarch64 machine: the checksums, that both archives hold
the same tree, --version and --probe, every bundled library loading, and the library screen
drawing frames under SDL's offscreen driver with the 1 GB devices' JVM settings.

Usage: verify_tarball.py <folder with the archives and SHA256SUMS> --version V --commit C --core C
Needs SDL2, EGL, GLES (Mesa), libatomic and zstd. Stdlib only; writes to a temporary folder."""
import argparse
import json
import os
import pathlib
import re
import sqlite3
import subprocess
import sys
import tempfile
import time

REPO = pathlib.Path(__file__).resolve().parents[2]


def run(cmd, env=None, timeout=300):
    print("+", " ".join(map(str, cmd)), flush=True)
    started = time.monotonic()
    p = subprocess.run([str(c) for c in cmd], env=env, capture_output=True, text=True, timeout=timeout)
    print(p.stdout + p.stderr, end="")
    print(f"= exit {p.returncode} after {time.monotonic() - started:.1f} s", flush=True)
    return p


def check(what, ok, detail=""):
    print(("ok   " if ok else "FAIL ") + what + (f": {detail}" if detail and not ok else ""), flush=True)
    if not ok:
        sys.exit(1)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("folder", type=pathlib.Path)
    for name in ("--version", "--commit", "--core"):
        ap.add_argument(name, required=True)
    args = ap.parse_args()
    folder = args.folder.resolve()
    name = f"joey64-{args.version}-linux-aarch64"

    sums = subprocess.run(["sha256sum", "-c", "SHA256SUMS"], cwd=folder, capture_output=True, text=True)
    print(sums.stdout + sums.stderr, end="")
    check("SHA256SUMS matches and covers both archives", sums.returncode == 0 and
          all(f"{name}.tar.{end}: OK" in sums.stdout for end in ("gz", "zst")))

    with tempfile.TemporaryDirectory(ignore_cleanup_errors=True) as td:
        td = pathlib.Path(td)
        for end, how in (("gz", "-xzf"), ("zst", "--zstd -xf")):
            (td / end).mkdir()
            check(f"unpack .tar.{end}", run(
                ["tar", *how.split(), folder / f"{name}.tar.{end}", "-C", td / end]).returncode == 0)
        check("both archives hold the same tree", run(["diff", "-r", td / "gz", td / "zst"]).returncode == 0)
        app = td / "gz" / name
        joey64 = app / "bin/joey64"

        # A home of its own; nothing may be written into the install (the image's is read-only).
        home, games = td / "home", td / "games"
        env = {k: v for k, v in os.environ.items()
               if not k.startswith(("JOEY64_", "XDG_", "JAVA", "LD_"))}
        env["HOME"] = str(home)
        home.mkdir()
        subprocess.run(["chmod", "-R", "a-w", str(app)], check=True)

        version = run([joey64, "--version"], env)
        check("--version", version.returncode == 0 and
              version.stdout.splitlines()[1:] == [
                  f"version: {args.version}", f"commit: {args.commit}", f"core: {args.core}"]
              and "not an official Joey64 release" in version.stdout)

        probe = run([joey64, "--probe"], env)
        check("--probe exits 0", probe.returncode == 0)
        facts = json.loads(probe.stdout)
        check("--probe: the shell library loaded and asked SDL",
              "KMSDRM" in [d.upper() for d in facts["sdlDrivers"]] and facts["kmsdrmCompiled"] is True)
        check("--probe: memory, CPUs and writable folders", facts["memTotalBytes"] > 0 and
              facts["cpuCount"] > 0 and set(facts["writable"].values()) == {True} and "fatal" not in facts)

        # Every library resolves all its symbols here (RTLD_NOW), Skiko excepted: it may meet the
        # stub libGL, so the drawing run below is its check.
        native = app / "lib/native"
        libs = [p for p in sorted(native.glob("*.so")) if "skiko" not in p.name]
        libs += sorted((app / "lib/core").glob("*.so"))
        check("the tarball has its libraries", len(libs) >= 7, repr(libs))
        for lib in libs:
            loaded = run([sys.executable, "-I", "-c", "import ctypes, sys; ctypes.CDLL(sys.argv[1])", lib],
                         {**env, "LD_LIBRARY_PATH": str(native)})
            check(f"loads: {lib.name}", loaded.returncode == 0)

        # The library screen, set up as thimsy-os's first run does, with one file that only has an
        # N64 header; it must draw, and open its database through the unpacked SQLite library.
        roms = games / "ROMs/n64"
        roms.mkdir(parents=True)
        header = bytearray(1 << 20)
        header[0:4] = b"\x80\x37\x12\x40"
        header[0x20:0x34] = b"JOEY64 CI TEST".ljust(20)
        header[0x3B:0x3F] = b"NCIE"
        (roms / "CI Test.z64").write_bytes(header)
        seed = REPO / "docs/linux/thimsy-os/first-run"
        check("first-run seed", run(["sh", seed / "first-run.sh"], {
            **env, "JOEY64_SEED_HOME": str(home), "JOEY64_SEED_GAMES": str(games),
            "JOEY64_SEED_LIB": str(seed)}).returncode == 0)
        for start in ("first", "second"):
            report = td / f"report-{start}.txt"
            shown = run([joey64], {
                **env, "SDL_VIDEODRIVER": "offscreen", "LIBGL_ALWAYS_SOFTWARE": "1",
                "JOEY64_ALLOW_DESKTOP": "1", "JOEY64_WINDOW": "640x480", "JOEY64_RENDER": "gl",
                "JOEY64_TIER": "constrained", "JOEY64_PROOF_FRAMES": "120",
                "JOEY64_PROOF_SCROLL": "1", "JOEY64_PROOF_TIMEOUT_MS": "20000",
                "JOEY64_REPORT": str(report)})
            text = report.read_text() if report.is_file() else ""
            print(text)
            # One result: the supervisor would hide an empty first run behind its restart.
            check(f"library screen draws ({start} start)", shown.returncode == 0
                  and re.findall(r"FRAMECHECK nonEmpty=(\w+)", text) == ["true"])
        written = sorted(p for p in home.rglob("*") if p.is_file())
        print("written:\n  " + "\n  ".join(f"{p.stat().st_size:>10} {p.relative_to(home)}" for p in written))
        library = sqlite3.connect(home / ".local/share/joey64/files/library.db")
        tables = [t for (t,) in library.execute("select name from sqlite_master where type='table'")]
        check("the library database lists the game", any(
            "CI Test.z64" in repr(row) for t in tables for row in library.execute(f'select * from "{t}"')),
            repr(tables))
        library.close()
        check("the tarball has the JVM's base class archive", (app / "jre/lib/server/classes.jsa").is_file())
        check("the tarball has the library's and the game's, for the folder the image has it in",
              all((app / f"lib/cds/joey64-{mode}.jsa").is_file() for mode in ("launcher", "game"))
              and (app / "lib/cds/place").read_text() == "/usr/lib/joey64\n")
        check("the first start in this other folder wrote the library's own class archive",
              any(p.suffix == ".jsa" for p in written))
        subprocess.run(["chmod", "-R", "u+w", str(app)], check=True)
    print("all passed")


if __name__ == "__main__":
    main()
