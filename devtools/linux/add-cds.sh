#!/bin/bash
# add-cds.sh FOLDER: puts the JVM's class archives into both release archives in FOLDER and writes
# SHA256SUMS' lines for them again: the base one with the runtime's own classes (jre/lib/server/classes.jsa),
# and one each for the library and the game (lib/cds/joey64-launcher.jsa, joey64-game.jsa) on top of it.
# Without them every start parses and verifies every class. The device could write the last two itself, but
# only as a run ends, which is seconds with somebody waiting (joey64_run.c, archive_options).
# For an aarch64 machine: only the target java can write them, and the tarball is linked on x86-64 (jlink
# cannot run the java it trims). It needs the libraries REQUIREMENTS names, to run the program once in each mode,
# and sudo, to have it in the image's folder meanwhile: a machine for this alone.
set -euo pipefail
folder=$(cd "$1" && pwd)
gz=$(ls "$folder"/joey64-*-linux-aarch64.tar.gz)
name=$(basename "$gz" .tar.gz)
work=$(mktemp -d)
repo=$(cd "$(dirname "$0")/../.." && pwd)
place=/usr/lib/joey64
trap 'if mountpoint -q "$place"; then sudo umount "$place"; fi; chmod -R u+w "${work:?}"; rm -rf "${work:?}"' EXIT
tar -xzf "$gz" -C "$work"
java=$work/$name/jre/bin/java
epoch=$(stat -c %Y "$java")
"$java" -Xshare:dump
test -s "$work/$name/jre/lib/server/classes.jsa"
# The image gives every file a time of its own: the archive must still be taken.
touch -d @1700000000 "$work/$name/jre/lib/modules"
"$java" -Xshare:on -XX:+UseSerialGC -version

# The JVM takes an archive only for the jars it was made from: the same paths, in the same order, of the same size.
# So the program runs where thimsy-os's package puts it, and lib/cds/place tells the supervisor where that was.
# It compares the jars' times too, unless the archive says 0 (SharedClassPathEntry::has_timestamp): the image gives
# them one that isn't known here.
find "$work/$name/lib/app" -name '*.jar' -exec touch -d @0 {} +
sudo mkdir -p "$place"
sudo mount --bind "$work/$name" "$place"
mkdir -p "$work/made" "$work/home" "$work/games/ROMs/n64"
python3 "$repo/linuxApp/src/test/e2e/make_rom.py" "$work/games/ROMs/n64/class archive.z64"
seed=$repo/docs/linux/thimsy-os/first-run
started() { # started ARGS: the program in the background, with no screen and nothing of this machine's
	env -i PATH="$PATH" HOME="$work/home" SDL_VIDEODRIVER=offscreen SDL_AUDIODRIVER=dummy LIBGL_ALWAYS_SOFTWARE=1 \
		VK_DRIVER_FILES=/nonexistent.json VK_ICD_FILENAMES=/nonexistent.json JOEY64_ALLOW_DESKTOP=1 \
		JOEY64_WINDOW=640x480 JOEY64_TIER=standard JOEY64_MAKE_ARCHIVES="$work/made" $more \
		"$place/bin/joey64" "$@" > "$work/log" 2>&1 &
	pid=$!
}
ended() { # ended MODE: it left with 0 and its archive is there
	code=0; wait $pid || code=$?
	if [ $code != 0 ] || [ ! -s "$work/made/joey64-$1.jsa" ]; then
		cat "$work/log"; echo "::error::no class archive for the $1 (exit $code)"; exit 1
	fi
}
env -i PATH="$PATH" HOME="$work/home" JOEY64_SEED_HOME="$work/home" JOEY64_SEED_GAMES="$work/games" \
	JOEY64_SEED_LIB="$seed" sh "$seed/first-run.sh"
more="JOEY64_PROOF_FRAMES=120 JOEY64_PROOF_SCROLL=1 JOEY64_PROOF_TIMEOUT_MS=20000"
started
ended launcher
more=
started "$work/games/ROMs/n64/class archive.z64"
for i in $(seq 240); do
	if grep -q 'game: running' "$work/log" || ! kill -0 $pid 2>/dev/null; then break; fi
	sleep 0.5
done
sleep 5
kill -TERM $pid || true
ended game
mkdir "$work/$name/lib/cds"
cp "$work"/made/*.jsa "$work/$name/lib/cds/"
echo "$place" > "$work/$name/lib/cds/place"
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
