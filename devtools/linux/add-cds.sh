#!/bin/bash
# add-cds.sh FOLDER: puts the JVM's base class archive (jre/lib/server/classes.jsa) into both release
# archives in FOLDER and writes SHA256SUMS' lines for them again. For an aarch64 machine: only the target
# java can write it, and the tarball is linked on x86-64 (jlink cannot run the java it trims). Without it
# the JVM can neither share the runtime's own classes nor write the per-mode archives joey64.jvmopts asks
# for, so every start parses and verifies every class.
set -euo pipefail
folder=$(cd "$1" && pwd)
gz=$(ls "$folder"/joey64-*-linux-aarch64.tar.gz)
name=$(basename "$gz" .tar.gz)
work=$(mktemp -d)
trap 'rm -rf "${work:?}"' EXIT
tar -xzf "$gz" -C "$work"
java=$work/$name/jre/bin/java
epoch=$(stat -c %Y "$java")
"$java" -Xshare:dump
test -s "$work/$name/jre/lib/server/classes.jsa"
# The image gives every file a time of its own: the archive must still be taken.
touch -d @1700000000 "$work/$name/jre/lib/modules"
"$java" -Xshare:on -XX:+UseSerialGC -version
# As :linuxApp:linuxTarball packs it.
pack() {
	tar --sort=name --owner=0 --group=0 --mode=u+rw,go-w,a+rX --numeric-owner --mtime="@$epoch" \
		-C "$work" -cf - "$name"
}
pack | zstd -q -19 -f -o "$folder/$name.tar.zst"
pack | gzip -n -9 > "$gz"
cd "$folder"
grep -v " $name\.tar\." SHA256SUMS > "$work/sums" || true
sha256sum "$name.tar.zst" "$name.tar.gz" >> "$work/sums"
cp "$work/sums" SHA256SUMS
cat SHA256SUMS
