#!/bin/sh
# Builds the Linux native host (design 02 sections 1-2, 10-11).
#   build-host.sh native    host arch + host tests + CTest (SDL disk audio, EGL surfaceless)
#   build-host.sh aarch64   cross build into build/linux-aarch64/host (needs the sysroot from
#                           make-sysroot.sh, clang and binutils-aarch64-linux-gnu; JOEY64_SYSROOT overrides)
# Output: build/linux-<arch>/host/libjoey64host.so + libjoey64sevenz.so (+ hosttest/).
# JAVA_HOME must point at a JDK 17+ (JNI headers). JOEY64_SDL2_PREFIX / JOEY64_VULKAN_HEADERS
# point at a sysroot or dev prefix when the system has no -dev packages.
set -e
MODE="${1:-native}"
HERE=$(cd "$(dirname "$0")/../.." && pwd)
case "$MODE" in
  native)
    ARCH=$(uname -m)
    BUILD="$HERE/build/linux-$ARCH/host"
    # The native build links the host glibc, so check-elf's baseline is the host's (the 2.31
    # baseline is the aarch64 sysroot build's, checked in the cross CI job).
    GLIBC=$(ldd --version 2>/dev/null | head -1 | grep -o '[0-9]*\.[0-9]*$' || echo 2.31)
    cmake -S "$HERE/app/src/main/cpp" -B "$BUILD" -DCMAKE_BUILD_TYPE=Release \
      -DJOEY64_HOST_TESTS=ON -DJOEY64_HOST_TEST_HOOKS=ON -DJOEY64_GLIBC_BASELINE="$GLIBC"
    cmake --build "$BUILD" -j"$(nproc)"
    cd "$BUILD" && SDL_AUDIODRIVER=disk EGL_PLATFORM=surfaceless ctest --output-on-failure
    ;;
  aarch64)
    BUILD="$HERE/build/linux-aarch64/host"
    SYSROOT="${JOEY64_SYSROOT:-$HERE/build/sysroot-aarch64}"
    [ -d "$SYSROOT" ] || { echo "no sysroot at $SYSROOT: run devtools/linux/make-sysroot.sh first"; exit 1; }
    JOEY64_SYSROOT="$SYSROOT" cmake -S "$HERE/app/src/main/cpp" -B "$BUILD" \
      -DCMAKE_BUILD_TYPE=Release \
      -DCMAKE_TOOLCHAIN_FILE="$HERE/devtools/linux/aarch64-linux-gnu.cmake" \
      -DJOEY64_SDL2_PREFIX="$SYSROOT/usr" \
      -DJOEY64_VULKAN_HEADERS="$SYSROOT/usr/include"
    cmake --build "$BUILD" -j"$(nproc)"
    python3 "$HERE/devtools/jni_symbols_test.py" \
      --linux-host "$BUILD/libjoey64host.so" --linux-sevenz "$BUILD/libjoey64sevenz.so"
    python3 "$HERE/devtools/linux/check-elf.py" \
      "$BUILD/libjoey64host.so" "$BUILD/libjoey64sevenz.so"
    ;;
  *) echo "usage: build-host.sh native|aarch64"; exit 2 ;;
esac
echo "host libraries in $BUILD"
