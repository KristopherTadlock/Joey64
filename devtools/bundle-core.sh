#!/bin/bash
# bundle-core.sh [libretro.so] : copies a core build into the package and writes its
# core-version record (committed), so the app's history says which core every build
# shipped. One script, two targets (item 14 section 5):
#   TARGET=android-arm64 (default): into app/src/main/jniLibs, core-version.txt.
#     Default source: the core's main build output. Run from Git Bash in the app
#     repo after building the core; commit core-version.txt with the change.
#   TARGET=linux-aarch64: into build/linux-aarch64/core/mupen64plus_next_libretro.so
#     (where :linuxApp:linuxTarball picks it up), core-version-linux.txt with the
#     same fields plus flags:. Default source: $CORE/joey64_libretro.so, the Linux
#     build devtools/linux/build-core.sh makes. CORE_REPO/CORE_BRANCH override the
#     recorded repo/branch for the stock-core fallback build, which also writes
#     "netplay: no" (docs/linux/building.md).
set -e
TARGET=${TARGET:-android-arm64}
CORE=${CORE:-/c/GithubProjects/joey64-core}  # another checkout: CORE=/c/GithubProjects/joey64-core-x devtools/bundle-core.sh
APP=$(cd "$(dirname "$0")/.." && pwd)
case "$TARGET" in
android-arm64|android)
    SRC=${1:-$CORE/libretro/libs/arm64-v8a/libretro.so}
    DST=$APP/app/src/main/jniLibs/arm64-v8a/libjoey64_libretro_android.so
    RECORD=$APP/core-version.txt
    HEADER="# The core bundled in app/src/main/jniLibs (written by devtools/bundle-core.sh; the .so itself is not committed)"
    ;;
linux-aarch64)
    SRC=${1:-$CORE/joey64_libretro.so}
    DST=${OUT:-$APP/build/linux-aarch64/core}/mupen64plus_next_libretro.so
    RECORD=$APP/core-version-linux.txt
    HEADER="# The core bundled in the Linux tarball's lib/core (written by devtools/bundle-core.sh TARGET=linux-aarch64; the .so itself is not committed)"
    ;;
*)
    echo "TARGET=$TARGET: want android-arm64 or linux-aarch64" >&2
    exit 1
    ;;
esac
[ -f "$SRC" ] || { echo "no core at $SRC"; exit 1; }
mkdir -p "$(dirname "$DST")"
cp "$SRC" "$DST"
if [ "$TARGET" = "android-arm64" ] || [ "$TARGET" = "android" ]; then
    rm -f "$(dirname "$DST")/libmupen64plus_next_libretro_android.so" # upstream's file name, used before the Joey64 rename
fi
dirty=$(git -C "$CORE" status --short --untracked-files=no 2>/dev/null | awk '{print $2}' | tr '\n' ' ')
new=$(mktemp)
{
  echo "$HEADER"
  echo "repo: ${CORE_REPO:-JoeysRetroHandhelds/joey64-core}"
  echo "branch: ${CORE_BRANCH:-$(git -C "$CORE" branch --show-current 2>/dev/null)}"
  echo "commit: $(git -C "$CORE" log -1 --format='%H %ci %s' 2>/dev/null | cut -c1-160)"
  echo "uncommitted: ${dirty:-none}"
  echo "built: $(date -r "$SRC" '+%Y-%m-%d %H:%M')"
  if [ "$TARGET" = "linux-aarch64" ]; then
      echo "flags: ${CORE_FLAGS:-platform=unix ARCH=aarch64 WITH_DYNAREC=aarch64 FORCE_GLES3=1 HAVE_PARALLEL_RDP=1 HAVE_PARALLEL_RSP=1}"
      case "${CORE_REPO:-JoeysRetroHandhelds/joey64-core}" in
          *joey64-core*) ;;
          *) echo "netplay: no" ;;
      esac
  fi
  echo "md5: $(md5sum "$DST" | cut -d' ' -f1)"
} > "$new"
# A rebuild that gave the recorded bytes leaves the committed record as it is.
if [ -f "$RECORD" ] && [ "$(grep -v '^built:' "$RECORD")" = "$(grep -v '^built:' "$new")" ]; then
    echo "same core as recorded"
else
    cp "$new" "$RECORD"
fi
rm -f "$new"
cat "$RECORD"
