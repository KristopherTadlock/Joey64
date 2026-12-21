#!/usr/bin/env python3
"""ELF check for the Linux host libraries (design 02 section 10): NEEDED only from the allowed
list, no libstdc++, RUNPATH $ORIGIN, highest GLIBC_ version at or below the baseline (2.31,
open question 3 decided), no undefined Android symbols. Run on the host libraries, librashader
and libvosk. Extra allowed NEEDED names: --allow libfoo.so.1 (repeatable)."""
import argparse, re, subprocess, sys

ALLOWED = {"libSDL2-2.0.so.0", "libEGL.so.1", "libGLESv2.so.2", "libz.so.1", "libm.so.6",
           "libc.so.6", "libdl.so.2", "libpthread.so.0", "librt.so.1", "libgcc_s.so.1",
           "ld-linux-aarch64.so.1", "ld-linux-x86-64.so.2"}
FORBIDDEN_UNDEF = ("__android_log", "AAudio", "ANativeWindow", "adrenotools")

def readelf(args, path):
    return subprocess.run(["readelf"] + args + [str(path)],
                          capture_output=True, text=True, check=True).stdout

def version_key(v):
    return tuple(int(x) for x in v.split("."))

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("libs", nargs="+")
    ap.add_argument("--baseline", default="2.31")
    ap.add_argument("--allow", action="append", default=[])
    ap.add_argument("--no-runpath", action="store_true",
                    help="prebuilt libraries with no RUNPATH of their own (libvosk)")
    args = ap.parse_args()
    allowed = ALLOWED | set(args.allow)
    fails = []
    for lib in args.libs:
        dyn = readelf(["-d"], lib)
        needed = re.findall(r"\(NEEDED\)\s+Shared library: \[([^\]]+)\]", dyn)
        for n in needed:
            if n not in allowed:
                fails.append(f"{lib}: NEEDED {n} not in the allowed list")
            if "libstdc++" in n and n not in allowed:
                fails.append(f"{lib}: NEEDED {n} (static libstdc++ expected)")
        runpath = re.findall(r"\((?:RUNPATH|RPATH)\)\s+Library runpath: \[([^\]]*)\]", dyn)
        if not args.no_runpath and "$ORIGIN" not in (runpath[0] if runpath else ""):
            fails.append(f"{lib}: RUNPATH {runpath} lacks $ORIGIN")
        vers = readelf(["--version-info"], lib)
        glibc = [version_key(v) for v in re.findall(r"GLIBC_([0-9.]+)", vers)]
        if glibc and max(glibc) > version_key(args.baseline):
            fails.append(f"{lib}: needs GLIBC_{'.'.join(map(str, max(glibc)))} > baseline {args.baseline}")
        undef = readelf(["--dyn-syms", "-W"], lib)
        for line in undef.splitlines():
            if " UND " in line:
                for bad in FORBIDDEN_UNDEF:
                    if bad in line:
                        fails.append(f"{lib}: undefined Android symbol: {line.strip()}")
        print(f"{lib}: NEEDED {needed}, RUNPATH {runpath}, max GLIBC "
              f"{'.'.join(map(str, max(glibc))) if glibc else '-'}")
    for f in fails:
        print("FAIL", f)
    print("FAILED" if fails else "all passed")
    return 1 if fails else 0

if __name__ == "__main__":
    sys.exit(main())
