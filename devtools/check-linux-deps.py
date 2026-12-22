#!/usr/bin/env python3
"""DT_NEEDED check for the Linux tarball (item 14 section 5): every ELF in
the staged tree may need only libraries that are in the tarball or on
REQUIREMENTS' system list, and no symbol of a newer glibc than the one
REQUIREMENTS names. Reads ELF headers with readelf; the allowed system
sonames come from the REQUIREMENTS file's "sonames:" line and the glibc
from its "glibc X.Y or newer", so the document and the check cannot drift.

Usage: check-linux-deps.py <staging-tree> [--requirements <file>]
Exit 1 with one line per offending library.
"""
import argparse
import os
import re
import subprocess
import sys


def needed_of(path, readelf="readelf"):
    """DT_NEEDED sonames of one ELF, or None when it is not an ELF."""
    with open(path, "rb") as f:
        if f.read(4) != b"\x7fELF":
            return None
    proc = subprocess.run([readelf, "-d", path], capture_output=True,
                          text=True, check=False)
    if proc.returncode != 0:
        # An ELF readelf cannot read must not pass as needing nothing.
        return ["<unreadable ELF: readelf failed>"]
    return re.findall(r"\(NEEDED\)\s+Shared library: \[([^\]]+)\]", proc.stdout)


def allowed_sonames(requirements_text):
    """The sonames: line of REQUIREMENTS, as a set."""
    for line in requirements_text.splitlines():
        if line.strip().startswith("sonames:"):
            return {s.strip() for s in line.split(":", 1)[1].split(",") if s.strip()}
    return set()


def check_tree(root, requirements_text, readelf="readelf"):
    """Problems: (elf, needed) pairs needing a library nobody provides."""
    allowed = allowed_sonames(requirements_text)
    bundled = set()
    elfs = []
    for dirpath, _dirs, files in os.walk(root):
        for name in files:
            path = os.path.join(dirpath, name)
            if os.path.islink(path):
                bundled.add(name)
                continue
            needed = needed_of(path, readelf)
            if needed is not None:
                bundled.add(name)
                elfs.append((path, needed))
    problems = []
    for path, needed in elfs:
        for soname in needed:
            if soname not in bundled and soname not in allowed:
                problems.append((path, soname))
    return problems


def newer_glibc(root, requirements_text, readelf="readelf"):
    """Problems: (elf, "GLIBC_x.y") pairs above REQUIREMENTS' glibc."""
    baseline = re.search(r"glibc (\d+)\.(\d+) or newer", requirements_text)
    if not baseline:
        return [("REQUIREMENTS", "no glibc baseline")]
    baseline = tuple(map(int, baseline.groups()))
    problems = []
    for dirpath, _dirs, files in os.walk(root):
        for name in files:
            path = os.path.join(dirpath, name)
            if os.path.islink(path) or needed_of(path, readelf) is None:
                continue
            out = subprocess.run([readelf, "--version-info", path],
                                 capture_output=True, text=True, check=False).stdout
            newest = max((tuple(map(int, v)) for v in
                          re.findall(r"GLIBC_(\d+)\.(\d+)", out)), default=(0, 0))
            if newest > baseline:
                problems.append((path, "GLIBC_%d.%d" % newest))
    return problems


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("tree")
    ap.add_argument("--requirements", default=None,
                    help="default: <tree>/share/joey64/REQUIREMENTS")
    args = ap.parse_args()
    req_path = args.requirements or os.path.join(
        args.tree, "share/joey64/REQUIREMENTS")
    with open(req_path) as f:
        requirements = f.read()
    problems = check_tree(args.tree, requirements)
    for path, soname in problems:
        print(f"FAIL {path}: NEEDED {soname} is neither in the tarball "
              f"nor on REQUIREMENTS' sonames list")
    newer = newer_glibc(args.tree, requirements)
    for path, version in newer:
        print(f"FAIL {path}: {version} is newer than the glibc REQUIREMENTS names")
    print("FAILED" if problems or newer else "all passed")
    return 1 if problems or newer else 0


if __name__ == "__main__":
    sys.exit(main())
