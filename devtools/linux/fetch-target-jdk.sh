#!/bin/sh
# The aarch64 JDK whose jmods jlink trims into the tarball's jre/: Eclipse Temurin, at the
# version and sha256 gradle/libs.versions.toml records. Unpacks to build/linux-aarch64/jdk;
# point JOEY64_TARGET_JDK there. JDK=<a local copy> skips the download.
set -e
HERE=$(cd "$(dirname "$0")/../.." && pwd)
pin() { sed -n "s/^$1 = \"\(.*\)\"/\1/p" "$HERE/gradle/libs.versions.toml"; }
VERSION=$(pin temurin-aarch64)
SHA256=$(pin temurin-sha256)
[ -n "$VERSION" ] && [ -n "$SHA256" ] || { echo "no temurin pin in gradle/libs.versions.toml"; exit 1; }
URL=https://api.adoptium.net/v3/binary/version/jdk-$(echo "$VERSION" | sed 's/+/%2B/')/linux/aarch64/jdk/hotspot/normal/eclipse
DST=${OUT:-$HERE/build/linux-aarch64/jdk}
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
if [ -n "$JDK" ]; then cp "$JDK" "$TMP/jdk.tar.gz"; else curl -fsSL --retry 5 -o "$TMP/jdk.tar.gz" "$URL"; fi
got=$(sha256sum "$TMP/jdk.tar.gz" | cut -d' ' -f1)
[ "$got" = "$SHA256" ] || { echo "Temurin $VERSION: sha256 $got, expected $SHA256"; exit 1; }
rm -rf "$DST"; mkdir -p "$DST"
tar -xzf "$TMP/jdk.tar.gz" -C "$DST" --strip-components=1
[ -f "$DST/jmods/java.base.jmod" ] || { echo "no jmods in $DST"; exit 1; }
echo "Temurin $VERSION linux/aarch64 (sha256 $SHA256) -> $DST"
