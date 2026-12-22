#!/bin/sh
# Cross-builds liblibrashader_capi.so for aarch64 Linux (design 02 section 9): same version as
# Android (v0.12.1), same features and path remapping as devtools/build-librashader.sh.
# Needs: a librashader checkout at v0.12.1, Rust with the aarch64-unknown-linux-gnu target,
# clang, llvm-strip (JOEY64_STRIP overrides), binutils-aarch64-linux-gnu and the sysroot (make-sysroot.sh). Not committed, like Android's.
# Usage: build-librashader.sh [librashader dir]
set -e
SRC="${1:-$HOME/librashader}"
HERE=$(cd "$(dirname "$0")/../.." && pwd)
SYSROOT="${JOEY64_SYSROOT:-$HERE/build/sysroot-aarch64}"
# rustc passes -nodefaultlibs and an explicit -lstdc++, so
# -static-libstdc++ is unused and the library would need the system's
# libstdc++.so.6 (design 02: static). A linker wrapper drops -lstdc++
# and links the sysroot's static archive instead.
LIBSTDCXX_A=$(ls "$SYSROOT"/usr/lib/gcc/aarch64-linux-gnu/*/libstdc++.a | head -1)
[ -n "$LIBSTDCXX_A" ] || { echo "no static libstdc++.a in $SYSROOT"; exit 1; }
LINKER_WRAPPER=$(mktemp)
trap 'rm -f "$LINKER_WRAPPER"' EXIT
cat > "$LINKER_WRAPPER" <<WRAPPER
#!/bin/sh
n=\$#
while [ \$n -gt 0 ]; do
  a=\$1; shift; n=\$((n - 1))
  [ "\$a" = "-lstdc++" ] || set -- "\$@" "\$a"
done
exec clang++ "\$@" "$LIBSTDCXX_A"
WRAPPER
chmod +x "$LINKER_WRAPPER"
export CARGO_TARGET_AARCH64_UNKNOWN_LINUX_GNU_LINKER="$LINKER_WRAPPER"
export CC_aarch64_unknown_linux_gnu="clang --target=aarch64-linux-gnu --sysroot=$SYSROOT --gcc-toolchain=$SYSROOT/usr"
export CXX_aarch64_unknown_linux_gnu="clang++ --target=aarch64-linux-gnu --sysroot=$SYSROOT --gcc-toolchain=$SYSROOT/usr"
cd "$SRC"
REMAP="\"--remap-path-prefix=$HOME/.cargo=/cargo\",\"--remap-path-prefix=$HOME/.rustup=/rustup\",\"--remap-path-prefix=$SRC=/librashader\""
RUSTFLAGS="-C link-arg=--target=aarch64-linux-gnu -C link-arg=--sysroot=$SYSROOT -C link-arg=--gcc-toolchain=$SYSROOT/usr -C link-arg=-static-libstdc++ -C link-arg=-fuse-ld=lld -C link-arg=-Wl,-rpath,\$ORIGIN" \
cargo build --config "target.aarch64-unknown-linux-gnu.rustflags=[$REMAP]" \
  --release --locked -p librashader-capi --target aarch64-unknown-linux-gnu \
  --no-default-features --features runtime-vulkan,runtime-opengl
OUT="$HERE/build/linux-aarch64/host"
mkdir -p "$OUT"
"${JOEY64_STRIP:-llvm-strip}" -o "$OUT/liblibrashader_capi.so" \
  target/aarch64-unknown-linux-gnu/release/liblibrashader_capi.so
sha256sum "$OUT/liblibrashader_capi.so" | tee "$OUT/liblibrashader_capi.so.sha256"
python3 "$HERE/devtools/linux/check-elf.py" --allow libdl.so.2 --allow libpthread.so.0 \
  --allow libgcc_s.so.1 "$OUT/liblibrashader_capi.so"
