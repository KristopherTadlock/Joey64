#!/bin/sh
# Cross-builds the shell's native part for the handheld: bin/joey64 (the supervisor),
# libjoey64shell.so and the stubs, into build/linux-aarch64/shell. Host builds go through
# Gradle (:linuxApp:buildNative).
#   build-shell.sh aarch64   needs the sysroot (make-sysroot.sh; JOEY64_SYSROOT overrides),
#                            clang, lld, and JAVA_HOME at a JDK 17+ (JNI headers)
set -e
HERE=$(cd "$(dirname "$0")/../.." && pwd)
[ "${1:-aarch64}" = aarch64 ] || { echo "usage: build-shell.sh aarch64"; exit 2; }
SYSROOT="${JOEY64_SYSROOT:-$HERE/build/sysroot-aarch64}"
[ -d "$SYSROOT" ] || { echo "no sysroot at $SYSROOT: run devtools/linux/make-sysroot.sh first"; exit 1; }
OUT="$HERE/build/linux-aarch64/shell"
JOEY64_SYSROOT="$SYSROOT" cmake -S "$HERE/linuxApp/src/main/cpp" -B "$HERE/build/linux-aarch64/shell-build" \
  -DCMAKE_BUILD_TYPE=Release -DJAVA_HOME="$JAVA_HOME" -DJOEY64_NATIVE_OUT="$OUT" \
  -DSDL2_PREFIX="$SYSROOT/usr" \
  -DCMAKE_TOOLCHAIN_FILE="$HERE/devtools/linux/aarch64-linux-gnu.cmake"
cmake --build "$HERE/build/linux-aarch64/shell-build" -j"$(nproc)"
python3 "$HERE/devtools/linux/check-elf.py" --no-runpath "$OUT/joey64" "$OUT/libjoey64shell.so" \
  "$OUT"/stubs/*/lib*.so.?
echo "shell in $OUT"
