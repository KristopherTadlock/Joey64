#!/bin/bash
# fetch-vosk.sh : puts vosk's speech library (libvosk.so, Apache-2.0) where the build expects it (not
# committed), for Hey You, Pikachu!'s Voice Recognition Unit (vru.cpp calls its C API through dlopen;
# no JNA, no Java part). One script, two targets (item 13 section 2):
#   TARGET=android (default): vosk-android 0.3.75 from Maven Central into the app's jniLibs. From
#     0.3.70 its arm64 libvosk.so is 16 KB-page aligned (every LOAD segment 0x4000), which every
#     native library of ours must be. The aar's sha1 is Maven's, the library's md5 is the one the
#     release check expects (app/build.gradle.kts checkBundledFiles). AAR=<a local copy> skips the
#     download. Run from Git Bash in the app repo.
#   TARGET=linux-aarch64: vosk's Linux aarch64 release beside the host library (RUNPATH $ORIGIN
#     finds it; item 14's launch script also puts lib/ on the path). 0.3.45 is the newest release
#     with a linux-aarch64 asset (0.3.50 has none; checked 2026-12-21). libvosk needs the system's
#     libstdc++.so.6 and libatomic.so.1; item 14's package must provide them.
set -e
APP=$(cd "$(dirname "$0")/.." && pwd)
TARGET=${TARGET:-android}
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
case "$TARGET" in
android)
    VER=0.3.75
    AAR_SHA1=40764b038a882055e1a57c33136c86ab9b7db2ee
    LIB_MD5=9e6ec65afe9e87c6d9b36ab15fd40146
    URL=https://repo1.maven.org/maven2/com/alphacephei/vosk-android/$VER/vosk-android-$VER.aar
    DST=$APP/app/src/main/jniLibs/arm64-v8a/libvosk.so
    if [ -n "$AAR" ]; then cp "$AAR" "$TMP/vosk.aar"; else curl -fsSL -o "$TMP/vosk.aar" "$URL"; fi
    got=$(sha1sum "$TMP/vosk.aar" | cut -d' ' -f1)
    [ "$got" = "$AAR_SHA1" ] || { echo "vosk-android-$VER.aar: sha1 $got, expected $AAR_SHA1"; exit 1; }
    unzip -q -o "$TMP/vosk.aar" jni/arm64-v8a/libvosk.so -d "$TMP"
    got=$(md5sum "$TMP/jni/arm64-v8a/libvosk.so" | cut -d' ' -f1)
    [ "$got" = "$LIB_MD5" ] || { echo "libvosk.so: md5 $got, expected $LIB_MD5"; exit 1; }
    mkdir -p "$(dirname "$DST")"
    cp "$TMP/jni/arm64-v8a/libvosk.so" "$DST"
    echo "libvosk.so from vosk-android $VER (md5 $LIB_MD5) -> $DST"
    ;;
linux-aarch64)
    VER=${JOEY64_VOSK_VERSION:-0.3.45}
    ZIP_SHA256=${JOEY64_VOSK_SHA256:-45e95d37755deb07568e79497d7feba8c03aee5a9e071df29961aa023fd94541}
    LIB_MD5=db80b672b898f2f4db80342bc0551e1a
    URL=https://github.com/alphacep/vosk-api/releases/download/v$VER/vosk-linux-aarch64-$VER.zip
    DST=${OUT:-$APP/build/linux-aarch64/host}/libvosk.so
    if [ -n "$ZIP" ]; then cp "$ZIP" "$TMP/vosk.zip"; else curl -fsSL --retry 5 -o "$TMP/vosk.zip" "$URL"; fi
    got=$(sha256sum "$TMP/vosk.zip" | cut -d' ' -f1)
    [ "$got" = "$ZIP_SHA256" ] || { echo "vosk-linux-aarch64-$VER.zip: sha256 $got, expected $ZIP_SHA256"; exit 1; }
    unzip -q -o "$TMP/vosk.zip" -d "$TMP"
    lib=$(find "$TMP" -name libvosk.so | head -1)
    [ -n "$lib" ] || { echo "no libvosk.so in vosk-linux-aarch64-$VER.zip"; exit 1; }
    got=$(md5sum "$lib" | cut -d' ' -f1)
    [ "$got" = "$LIB_MD5" ] || { echo "libvosk.so: md5 $got, expected $LIB_MD5"; exit 1; }
    mkdir -p "$(dirname "$DST")"
    cp "$lib" "$DST"
    echo "libvosk.so from vosk linux-aarch64 $VER (md5 $LIB_MD5) -> $DST"
    python3 "$APP/devtools/linux/check-elf.py" --allow libatomic.so.1 --allow libstdc++.so.6 \
        --no-runpath "$DST"
    ;;
*)
    echo "TARGET=$TARGET: want android or linux-aarch64" >&2
    exit 1
    ;;
esac
