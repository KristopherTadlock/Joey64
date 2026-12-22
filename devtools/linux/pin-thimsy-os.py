#!/usr/bin/env python3
"""Pin a Joey64 Linux release tarball for thimsy-os (item 15 section 2).

Writes a filled joey64.mk and a joey64.hash into --out, from the
templates in docs/linux/thimsy-os/buildroot/. The hash is computed
from the tarball itself, never typed: T1 pins one tarball from the
fork's releases by SHA-256, as Android pins the APK. Refuses a
tarball whose name does not carry the version, a version with
placeholder characters, and any template placeholder left unfilled.

Usage:
  pin-thimsy-os.py --tarball joey64-0.2.18-linux-aarch64.tar.zst \
      --version 0.2.18 \
      --site https://github.com/KristopherTadlock/Joey64/releases/download/v0.2.18 \
      --actual-source-tarball Joey64-<commit>.tar.gz \
      --actual-source-site https://github.com/KristopherTadlock/Joey64/archive \
      --out /path/to/thimsy-os/linux/package/joey64
"""
import argparse
import hashlib
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
TEMPLATE = ROOT / "docs/linux/thimsy-os/buildroot/joey64.mk.in"


def fail(msg):
    print(f"pin-thimsy-os: {msg}", file=sys.stderr)
    return 1


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--tarball", required=True, type=pathlib.Path)
    ap.add_argument("--version", required=True)
    ap.add_argument("--site", required=True)
    ap.add_argument("--actual-source-tarball", required=True)
    ap.add_argument("--actual-source-site", required=True)
    ap.add_argument("--out", required=True, type=pathlib.Path)
    args = ap.parse_args(argv)

    if not re.fullmatch(r"[0-9][0-9A-Za-z.+-]*", args.version):
        return fail(f"version {args.version!r} is not a release version")
    expected = f"joey64-{args.version}-linux-aarch64.tar.zst"
    if args.tarball.name != expected:
        return fail(f"tarball must be named {expected}, got {args.tarball.name}")
    if not args.tarball.is_file():
        return fail(f"no such tarball: {args.tarball}")
    for name, value in [("site", args.site),
                        ("actual-source-site", args.actual_source_site)]:
        if not value.startswith("https://") or "@" in value:
            return fail(f"--{name} must be an https URL with no placeholder")
    if "@" in args.actual_source_tarball or "/" in args.actual_source_tarball:
        return fail("--actual-source-tarball is a file name, no placeholder")

    digest = hashlib.sha256(args.tarball.read_bytes()).hexdigest()
    mk = TEMPLATE.read_text()
    for token, value in [("@VERSION@", args.version),
                         ("@SITE@", args.site.rstrip("/")),
                         ("@ACTUAL_SOURCE_TARBALL@", args.actual_source_tarball),
                         ("@ACTUAL_SOURCE_SITE@", args.actual_source_site.rstrip("/"))]:
        mk = mk.replace(token, value)
    if re.search(r"@[A-Z_]+@", mk):
        return fail("a template placeholder was left unfilled")

    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / "joey64.mk").write_text(mk)
    (args.out / "joey64.hash").write_text(
        f"# Locally computed from the fork release tarball (item 15).\n"
        f"sha256  {digest}  {expected}\n")
    print(f"pinned {expected}\n  sha256 {digest}\n  -> {args.out}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
