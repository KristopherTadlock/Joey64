#!/bin/sh
# Android unchanged proof (design 02 section 12): exported symbols and NEEDED/SONAME of the two
# native libraries must be identical between two APKs.
#   compare-android-so.sh <before.apk> <after.apk>
set -e
[ $# -eq 2 ] || { echo "usage: compare-android-so.sh <before.apk> <after.apk>"; exit 2; }
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
BEFORE=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
AFTER=$(cd "$(dirname "$2")" && pwd)/$(basename "$2")
fail=0
for lib in libjoey64host.so libjoey64sevenz.so; do
  for side in 1 2; do
    apk=$BEFORE; [ $side -eq 2 ] && apk=$AFTER
    (cd "$TMP" && unzip -q -o "$apk" "lib/arm64-v8a/$lib" -d "apk$side")
    nm -D --defined-only "$TMP/apk$side/lib/arm64-v8a/$lib" | awk '{print $NF}' | sort > "$TMP/$lib.$side.syms"
    readelf -d "$TMP/apk$side/lib/arm64-v8a/$lib" | grep -E 'NEEDED|SONAME' > "$TMP/$lib.$side.dyn" || true
  done
  if ! diff -u "$TMP/$lib.1.syms" "$TMP/$lib.2.syms"; then echo "$lib: exports differ"; fail=1; fi
  if ! diff -u "$TMP/$lib.1.dyn" "$TMP/$lib.2.dyn"; then echo "$lib: NEEDED/SONAME differ"; fail=1; fi
done
[ $fail -eq 0 ] && echo "identical exports and NEEDED/SONAME"
exit $fail
