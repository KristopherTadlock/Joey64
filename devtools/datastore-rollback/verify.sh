#!/bin/sh
# Prove the DataStore 1.0.0 -> 1.1.7 format story both ways, and that the
# committed golden fixture is exactly what 1.0.0 writes:
#   1. write with 1.0.0, compare bytes with the fixture
#   2. read that file with 1.1.7 (upgrade)
#   3. write with 1.1.7, read + edit with 1.0.0 (rollback)
# Needs: java, curl, and a Kotlin compiler (kotlinc, or set KOTLIN_COMPILER_JAR
# to a kotlin-compiler-embeddable jar), and network access: it downloads 13
# jars from Google Maven / Maven Central into a temp dir (nothing is
# installed). The downloads are not checksum-verified; this proves the
# format story against whatever those repositories serve, so run it where
# that trust is acceptable.
set -eu
cd "$(dirname "$0")/../.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
fetch() { curl -fsSL -o "$work/$1" "$2"; }
g=https://dl.google.com/dl/android/maven2/androidx/datastore
m=https://repo.maven.apache.org/maven2
fetch core-1.0.0.jar        $g/datastore-core/1.0.0/datastore-core-1.0.0.jar
fetch prefs-1.0.0.jar       $g/datastore-preferences-core/1.0.0/datastore-preferences-core-1.0.0.jar
fetch core-1.1.7.jar        $g/datastore-core-jvm/1.1.7/datastore-core-jvm-1.1.7.jar
fetch core-okio-1.1.7.jar   $g/datastore-core-okio-jvm/1.1.7/datastore-core-okio-jvm-1.1.7.jar
fetch prefs-1.1.7.jar       $g/datastore-preferences-core-jvm/1.1.7/datastore-preferences-core-jvm-1.1.7.jar
fetch protobuf.jar          $g/datastore-preferences-proto/1.1.7/datastore-preferences-proto-1.1.7.jar
fetch extproto.jar          $g/datastore-preferences-external-protobuf/1.1.7/datastore-preferences-external-protobuf-1.1.7.jar
fetch coroutines.jar        $m/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.7.3/kotlinx-coroutines-core-jvm-1.7.3.jar
fetch okio.jar              $m/com/squareup/okio/okio-jvm/3.4.0/okio-jvm-3.4.0.jar
fetch annotations.jar       $m/org/jetbrains/annotations/13.0/annotations-13.0.jar
fetch trove.jar             $m/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar
fetch stdlib.jar            $m/org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar
# The embeddable compiler needs kotlin-reflect beside it; without it the
# KOTLIN_COMPILER_JAR path dies in argument parsing.
fetch reflect.jar           $m/org/jetbrains/kotlin/kotlin-reflect/2.0.21/kotlin-reflect-2.0.21.jar
compile() { # outdir, classpath
    # Language/api pinned to the fetched stdlib (2.0.21): a newer compiler
    # otherwise emits calls (SpillingKt) the runtime stdlib does not have.
    if command -v kotlinc >/dev/null; then
        kotlinc -language-version 2.0 -api-version 2.0 -cp "$2" -d "$1" devtools/datastore-rollback/Main.kt
    elif [ -n "${KOTLIN_COMPILER_JAR:-}" ]; then
        java -cp "$KOTLIN_COMPILER_JAR:$work/stdlib.jar:$work/reflect.jar:$work/coroutines.jar:$work/trove.jar:$work/annotations.jar" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
            -language-version 2.0 -api-version 2.0 -cp "$2" -d "$1" devtools/datastore-rollback/Main.kt
    else
        echo "need kotlinc or KOTLIN_COMPILER_JAR" >&2; exit 1
    fi
}
cp100="$work/core-1.0.0.jar:$work/prefs-1.0.0.jar:$work/coroutines.jar:$work/stdlib.jar"
cp117="$work/core-1.1.7.jar:$work/core-okio-1.1.7.jar:$work/prefs-1.1.7.jar:$work/protobuf.jar:$work/extproto.jar:$work/coroutines.jar:$work/okio.jar:$work/stdlib.jar"
compile "$work/classes100" "$cp100"
compile "$work/classes117" "$cp117"
run100() { java -cp "$work/classes100:$cp100" MainKt "$@"; }
run117() { java -cp "$work/classes117:$cp117" MainKt "$@"; }

run100 write "$work/from100.preferences_pb"
base64 -d app/src/test/java/com/joeysretro/joey64/launcher/settings/datastore-1.0.0.preferences_pb.b64 > "$work/fixture.preferences_pb"
# Not `cmp ... && echo`: under set -e a failing cmp on the left of && does
# not exit, so the check could never fail the script.
cmp "$work/from100.preferences_pb" "$work/fixture.preferences_pb"
echo "fixture == 1.0.0 write"
run117 read "$work/from100.preferences_pb"
run117 write "$work/from117.preferences_pb"
cmp "$work/from117.preferences_pb" "$work/fixture.preferences_pb"
echo "1.1.7 write == fixture bytes"
run100 read "$work/from117.preferences_pb"
run100 edit "$work/from117.preferences_pb"
echo "DataStore upgrade + rollback OK"
