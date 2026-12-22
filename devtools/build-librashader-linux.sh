#!/bin/sh
# Item 11 section 7: liblibrashader_capi.so for aarch64 Linux -- the same
# v0.12.1 checkout, features and remap as Android's build-librashader.sh,
# target aarch64-unknown-linux-gnu (glibc, no libc++_shared.so). The build
# itself is devtools/linux/build-librashader.sh (item 2); this is the name
# item 11's design and the Linux CI job call. Output:
# build/linux-aarch64/host/liblibrashader_capi.so; item 14 puts it in the
# tarball's library folder, and devtools/librashader-notice.py regenerates
# the licence file for that build.
set -e
HERE=$(cd "$(dirname "$0")/.." && pwd)
exec "$HERE/devtools/linux/build-librashader.sh" "$@"
