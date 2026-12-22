#!/bin/sh
# Pinned arm64 sysroot (design 02 section 2): see make_sysroot.py.
set -e
exec python3 "$(dirname "$0")/make_sysroot.py" "$@"
