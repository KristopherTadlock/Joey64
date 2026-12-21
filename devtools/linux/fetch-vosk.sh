#!/bin/sh
# Fetches vosk's Linux aarch64 release libvosk.so (design 02 section 9), beside the host library
# (RUNPATH $ORIGIN finds it). 0.3.45 is the newest release with a linux-aarch64 asset (0.3.50 has
# none; checked 2026-12-21). Not committed, like Android's. libvosk needs the system's
# libstdc++.so.6 and libatomic.so.1 (glibc 2.17 is fine); item 14's package must provide them.
set -e
VER="${JOEY64_VOSK_VERSION:-0.3.45}"
SHA256="${JOEY64_VOSK_SHA256:-45e95d37755deb07568e79497d7feba8c03aee5a9e071df29961aa023fd94541}"
HERE=$(cd "$(dirname "$0")/../.." && pwd)
OUT="$HERE/build/linux-aarch64/host"
URL="https://github.com/alphacep/vosk-api/releases/download/v$VER/vosk-linux-aarch64-$VER.zip"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
curl -fsSL -o "$TMP/vosk.zip" "$URL"
got=$(sha256sum "$TMP/vosk.zip" | cut -d' ' -f1)
[ "$got" = "$SHA256" ] || { echo "vosk zip sha256 $got, expected $SHA256"; exit 1; }
unzip -q -o "$TMP/vosk.zip" -d "$TMP"
mkdir -p "$OUT"
cp "$(find "$TMP" -name libvosk.so | head -1)" "$OUT/"
md5sum "$OUT/libvosk.so"
python3 "$HERE/devtools/linux/check-elf.py" --allow libatomic.so.1 --allow libstdc++.so.6 \
  --no-runpath "$OUT/libvosk.so"
