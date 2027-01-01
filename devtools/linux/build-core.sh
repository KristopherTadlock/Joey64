#!/bin/sh
# Builds joey64-core for aarch64 glibc (item 14 section 5) from the commit
# core-version-linux.txt records (this fork's joey64-core: Android's core
# and the fork's own work on the OpenGL ES renderers), with GLES3
# and parallel-RDP/RSP built in, so one core serves GLideN64 on GLES and
# parallel-RDP where Vulkan exists.
#
#   CORE=<joey64-core checkout> devtools/linux/build-core.sh
#
# Needs clang (JOEY64_CLANG_BIN for its folder), an lld named ld.lld on
# PATH or JOEY64_LLD, and the pinned sysroot (make-sysroot.sh;
# JOEY64_SYSROOT overrides). Two flags the Android build does not need:
# -D_GNU_SOURCE (pthread_setname_np is undeclared in glibc without it;
# bionic declares it always) and -static-libstdc++ -static-libgcc (the
# tarball must not need the build machine's libstdc++). The result is
# stripped and bundled with TARGET=linux-aarch64, which writes
# core-version-linux.txt; commit that record with the change that needs it.
# For another core, write its repo, branch and commit there first.
set -e
HERE=$(cd "$(dirname "$0")/../.." && pwd)
CORE=${CORE:-$HERE/../joey64-core}
SYSROOT=${JOEY64_SYSROOT:-$HERE/build/sysroot-aarch64}
[ -d "$CORE" ] || { echo "no joey64-core checkout at $CORE (set CORE=)"; exit 1; }
[ -d "$SYSROOT" ] || { echo "no sysroot at $SYSROOT: run devtools/linux/make-sysroot.sh first"; exit 1; }
if [ -n "$JOEY64_CLANG_BIN" ]; then PATH="$JOEY64_CLANG_BIN:$PATH"; export PATH; fi
command -v clang >/dev/null || { echo "clang not on PATH (set JOEY64_CLANG_BIN)"; exit 1; }
LLD=${JOEY64_LLD:-$(command -v ld.lld || true)}
[ -n "$LLD" ] || { echo "no ld.lld on PATH (set JOEY64_LLD; the NDK's lld works, named ld.lld)"; exit 1; }

# The commit the record names: building another one is a deliberate act.
WANT=$(sed -n 's/^commit: \([0-9a-f]*\).*/\1/p' "$HERE/core-version-linux.txt")
HAVE=$(git -C "$CORE" rev-parse HEAD 2>/dev/null || echo unknown)
if [ "$HAVE" != "$WANT" ] && [ -z "$JOEY64_CORE_ANY_COMMIT" ]; then
    echo "core checkout is at $HAVE, core-version-linux.txt records $WANT"
    echo "check that commit out, or JOEY64_CORE_ANY_COMMIT=1 to build this one anyway"
    exit 1
fi
BRANCH=$(sed -n 's/^branch: //p' "$HERE/core-version-linux.txt")
REPO=$(sed -n 's/^repo: //p' "$HERE/core-version-linux.txt")
# The core's own time for __DATE__ and __TIME__: the same source gives the same bytes in any commit of Joey64.
SOURCE_DATE_EPOCH=$(git -C "$CORE" log -1 --format=%ct)
export SOURCE_DATE_EPOCH

cd "$CORE"
make -j"${JOBS:-2}" platform=unix ARCH=aarch64 WITH_DYNAREC=aarch64 \
    FORCE_GLES3=1 HAVE_PARALLEL_RDP=1 HAVE_PARALLEL_RSP=1 \
    CC="clang --target=aarch64-linux-gnu --sysroot=$SYSROOT --gcc-toolchain=$SYSROOT/usr -D_GNU_SOURCE" \
    CXX="clang++ --target=aarch64-linux-gnu --sysroot=$SYSROOT --gcc-toolchain=$SYSROOT/usr -D_GNU_SOURCE -fuse-ld=$LLD -static-libstdc++ -static-libgcc" \
    CC_AS="clang --target=aarch64-linux-gnu --sysroot=$SYSROOT" \
    AR="${AR:-llvm-ar}"
STRIP=${JOEY64_STRIP:-llvm-strip}
"$STRIP" joey64_libretro.so
python3 "$HERE/devtools/linux/check-elf.py" \
    --allow libEGL.so.1 --allow libGLESv2.so.2 --no-runpath joey64_libretro.so
CORE="$CORE" CORE_REPO="$REPO" CORE_BRANCH="$BRANCH" TARGET=linux-aarch64 \
    "$HERE/devtools/bundle-core.sh" "$CORE/joey64_libretro.so"
