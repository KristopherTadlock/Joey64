#!/bin/sh
# Item 13 section 7 (open question 2, option b): one full Noto Sans CJK face,
# one weight, OFL 1.1, as the Linux font fallback for zh-CN/zh-TW (Rubik has
# no CJK; the handheld image's fonts are not relied on). Not committed, like
# libvosk; item 14's package runs this and ships the OFL licence text.
# NotoSansCJKsc-Regular.otf from notofonts/noto-cjk at a fixed commit (main on 2026-12-21).
set -e
SHA256=2c76254f6fc379fddfce0a7e84fb5385bb135d3e399294f6eeb6680d0365b74b
URL=https://github.com/notofonts/noto-cjk/raw/f8d157532fbfaeda587e826d4cd5b21a49186f7c/Sans/OTF/SimplifiedChinese/NotoSansCJKsc-Regular.otf
HERE=$(cd "$(dirname "$0")/../.." && pwd)
DST=${OUT:-$HERE/linuxApp/fonts}/noto_sans_cjk.otf
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
if [ -n "$FONT" ]; then cp "$FONT" "$TMP/noto_sans_cjk.otf"; else curl -fsSL --retry 5 -o "$TMP/noto_sans_cjk.otf" "$URL"; fi
got=$(sha256sum "$TMP/noto_sans_cjk.otf" | cut -d' ' -f1)
[ "$got" = "$SHA256" ] || { echo "NotoSansCJKsc-Regular.otf: sha256 $got, expected $SHA256"; exit 1; }
mkdir -p "$(dirname "$DST")"
cp "$TMP/noto_sans_cjk.otf" "$DST"
echo "Noto Sans CJK SC Regular (OFL, sha256 $SHA256) -> $DST"
