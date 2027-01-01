#!/bin/sh
# Supervisor test (design 03 Testing/Host): tier from a fake /proc/meminfo,
# second instance refused (exit 4, pid named), exit codes 0/10/11/12, a
# game crash writing result.json and returning to the launcher, a
# frontend game's crash exiting, and three launcher crashes in 60 s
# stopping with last-crash.txt.
# Usage: joey64_run_test.sh <path-to-joey64-binary>
set -eu
BIN="$1"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
# The caller's session must not steer the supervisor: a desktop's or CI runner's
# XDG_RUNTIME_DIR moves the lock, and a JOEY64_HOME would get this test's exit records.
unset XDG_RUNTIME_DIR JOEY64_HOME JOEY64_TIER
export XDG_DATA_HOME="$WORK/data"
mkdir -p "$WORK/bin" "$WORK/lib/native/stubs" "$WORK/cache"
cp "$BIN" "$WORK/bin/joey64"
# Real shell library if present (the supervisor LD_PRELOADs it).
if [ -f "$(dirname "$BIN")/libjoey64shell.so" ]; then
    cp "$(dirname "$BIN")/libjoey64shell.so" "$WORK/lib/native/"
else
    touch "$WORK/lib/native/libjoey64shell.so"
fi
cat > "$WORK/joey64.jvmopts" <<'EOF'
[common]
-Dcommon=1
[constrained]
-Xmx128m
[standard]
-Xmx256m
[roomy]
-Xmx384m
EOF

# Fake java: logs its arguments, then exits with the next code from the
# sequence file (or kills itself with SIGTERM when the code is "sig").
cat > "$WORK/fake-java" <<'EOF'
#!/bin/sh
echo "archive=${JOEY64_ARCHIVE-unset} $@" >> "$JOEY64_TEST_LOG"
code=$(head -n 1 "$JOEY64_TEST_SEQ")
tail -n +2 "$JOEY64_TEST_SEQ" > "$JOEY64_TEST_SEQ.tmp"
mv "$JOEY64_TEST_SEQ.tmp" "$JOEY64_TEST_SEQ"
echo "fake-java stderr line" >&2
echo "${PAN_MESA_DEBUG-unset}" > "$JOEY64_TEST_LOG.pan"
# Joey64's own answer to where its cache is (JvmAppDirs.resolve).
cache=${JOEY64_HOME:+$JOEY64_HOME/cache}; cache=${cache:-$XDG_CACHE_HOME/joey64}
[ -z "${JOEY64_TEST_SESSION:-}" ] || printf '%s\n' "$JOEY64_TEST_SESSION" > "$cache/run/session"
# In game mode, report progress as game mode does each second.
case "$*" in *--mode=game*)
    if [ -n "${JOEY64_TEST_PROGRESS:-}" ]; then
        mkdir -p "$cache/run"
        printf '%s\n' "$JOEY64_TEST_PROGRESS" > "$cache/run/progress"
    fi ;;
esac
# As the JVM's class archive: written by a run that finds none, never changed.
[ -z "${JOEY64_TEST_ARCHIVE:-}" ] || [ -e "$JOEY64_TEST_ARCHIVE" ] || echo "$code" > "$JOEY64_TEST_ARCHIVE"
if [ "$code" = "sig" ]; then kill -TERM $$; fi
if [ "$code" = "sleep" ]; then sleep 30 >/dev/null 2>&1; exit 0; fi
# on-term:N exits N on SIGTERM; on-term:save takes 7 s to write its save first;
# on-term:never ignores it.
case "$code" in on-term:*)
    case "${code#on-term:}" in
        save) trap 'sleep 7; echo saved > "$JOEY64_TEST_LOG.save"; exit 0' TERM ;;
        never) trap '' TERM ;;
        *) trap "exit ${code#on-term:}" TERM ;;
    esac
    echo ready > "$JOEY64_TEST_LOG.ready"
    i=0
    while [ $i -lt 30 ]; do sleep 1 > /dev/null 2>&1 & wait $! || true; i=$((i + 1)); done
    exit 0 ;;
esac
exit "$code"
EOF
chmod +x "$WORK/fake-java"

run_supervisor() {
    JOEY64_JAVA="$WORK/fake-java" \
    XDG_CACHE_HOME="$WORK/cache" \
    XDG_CONFIG_HOME="$WORK/config" \
    JOEY64_TEST_LOG="$WORK/log" \
    JOEY64_TEST_SEQ="$WORK/seq" \
    JOEY64_MEMINFO="$WORK/meminfo" \
        "$WORK/bin/joey64" "$@"
}

fail() { echo "FAIL: $1" >&2; cat "$WORK/log" 2>/dev/null >&2; exit 1; }

# 1. Tier: 1 GB -> constrained flags; exit 10 -> game, 11 -> launcher, 0 -> leave.
printf 'MemTotal:        1048576 kB\n' > "$WORK/meminfo"
printf '10\n11\n0\n' > "$WORK/seq"
: > "$WORK/log"
run_supervisor || fail "round trip should exit 0"
grep -q -- '-Xmx128m' "$WORK/log" || fail "constrained tier flags not passed"
grep -q -- '--mode=launcher' "$WORK/log" || fail "launcher mode not started"
grep -q -- '--mode=game' "$WORK/log" || fail "game mode not started after exit 10"
[ "$(grep -c -- '--mode=launcher' "$WORK/log")" = "2" ] || fail "launcher not restarted after exit 11"
echo "ok: tier + 10/11/0 round trip"

# 2. Tier: 8 GB -> roomy.
printf 'MemTotal:        8388608 kB\n' > "$WORK/meminfo"
printf '0\n' > "$WORK/seq"
: > "$WORK/log"
run_supervisor || fail "roomy run should exit 0"
grep -q -- '-Xmx384m' "$WORK/log" || fail "roomy tier flags not passed"
echo "ok: roomy tier"

# 2b. Panfrost draws without its compressed textures, unless the environment says something itself.
printf '0\n' > "$WORK/seq"
(unset PAN_MESA_DEBUG; run_supervisor) || fail "run without PAN_MESA_DEBUG should exit 0"
[ "$(cat "$WORK/log.pan")" = "noafbc" ] || fail "PAN_MESA_DEBUG not set"
printf '0\n' > "$WORK/seq"
(export PAN_MESA_DEBUG=linear; run_supervisor) || fail "run with PAN_MESA_DEBUG should exit 0"
[ "$(cat "$WORK/log.pan")" = "linear" ] || fail "PAN_MESA_DEBUG of the environment replaced"
echo "ok: PAN_MESA_DEBUG"

# 3. Exit 12 restarts game mode; 11 returns to the library.
printf '10\n12\n11\n0\n' > "$WORK/seq"
: > "$WORK/log"
run_supervisor || fail "restart round trip should exit 0"
[ "$(grep -c -- '--mode=game' "$WORK/log")" = "2" ] || fail "exit 12 should restart game mode"
echo "ok: exit 12 restarts game mode"

# 4. A game crash writes result.json (framesDrawn from progress) and
#    starts the launcher, which can then leave cleanly.
printf '10\n7\n0\n' > "$WORK/seq"
: > "$WORK/log"
JOEY64_TEST_PROGRESS=4242 run_supervisor || fail "game crash should return to launcher, then exit 0"
grep -q '"ended":"crash"' "$WORK/cache/joey64/run/result.json" || fail "crash result.json missing"
grep -q '"framesDrawn":4242' "$WORK/cache/joey64/run/result.json" || fail "crash framesDrawn not from progress"
[ "$(grep -c -- '--mode=launcher' "$WORK/log")" = "2" ] || fail "launcher not restarted after game crash"
echo "ok: game crash -> result.json + launcher"

# 4b. A signal-killed game takes the same crash path.
printf '10\nsig\n0\n' > "$WORK/seq"
: > "$WORK/log"
run_supervisor || fail "signal-killed game should return to launcher"
grep -q '"ended":"crash"' "$WORK/cache/joey64/run/result.json" || fail "signal crash result.json missing"
echo "ok: signal game crash -> launcher"

# 4c. A frontend-started game's crash exits instead (returnTo frontend).
mkdir -p "$WORK/cache/joey64/run"
printf '{"v":1,"mode":"game","kind":"start","returnTo":"frontend","extras":{}}\n' \
    > "$WORK/cache/joey64/run/next.json"
printf '10\n7\n0\n' > "$WORK/seq"
: > "$WORK/log"
set +e; run_supervisor; code=$?; set -e
[ "$code" = "70" ] || fail "frontend game crash should exit 70, got $code"
[ "$(wc -l < "$WORK/log")" = "2" ] || fail "frontend game crash should not start the launcher"
echo "ok: frontend game crash exits"

# 4d. Three launcher crashes within 60 s stop with last-crash.txt
#     (exit codes and the child's last stderr lines).
printf '7\n7\n7\n0\n' > "$WORK/seq"
: > "$WORK/log"
set +e; run_supervisor; code=$?; set -e
[ "$code" = "70" ] || fail "launcher crash loop should stop with 70, got $code"
[ "$(wc -l < "$WORK/log")" = "3" ] || fail "launcher should be tried exactly 3 times"
grep -q 'exit codes: 7 7 7' "$WORK/cache/joey64/run/last-crash.txt" || fail "last-crash.txt codes missing"
grep -q 'fake-java stderr line' "$WORK/cache/joey64/run/last-crash.txt" || fail "last-crash.txt log lines missing"
echo "ok: launcher crash-loop guard"

# 5. Second instance refused while the lock is held: in the cache without a runtime
# directory, else in $XDG_RUNTIME_DIR.
second_instance() { # second_instance LOCK_FILE
    printf '0\n' > "$WORK/seq"
    mkdir -p "$(dirname "$1")"
    # Hold the lock from a background process.
    python3 -c "
import fcntl, time, sys
import os
f = open(sys.argv[1], 'w')
fcntl.flock(f, fcntl.LOCK_EX)
f.write(str(os.getpid()) + '\n'); f.flush()
print('locked', flush=True)
time.sleep(10)
" "$1" > "$WORK/lock.out" &
    LOCK_PID=$!
    sleep 1
    set +e
    run_supervisor 2> "$WORK/second.err"
    code=$?
    set -e
    kill $LOCK_PID 2>/dev/null || true
    [ "$code" = "4" ] || fail "second instance should exit 4, got $code (lock $1)"
    grep -q 'Joey64 is already running (pid ' "$WORK/second.err" || fail "second instance message missing"
}
second_instance "$WORK/cache/joey64/run/joey64.lock"
export XDG_RUNTIME_DIR="$WORK/runtime"
second_instance "$WORK/runtime/joey64/joey64.lock"
unset XDG_RUNTIME_DIR
echo "ok: second instance refused"

# SIGTERM to the supervisor: forwarded to the child; its death by that
# signal is a shutdown (exit 0), not a crash to relaunch from.
printf 'sleep\n' > "$WORK/seq"
: > "$WORK/log"
JOEY64_JAVA="$WORK/fake-java" XDG_CACHE_HOME="$WORK/cache" \
JOEY64_TEST_LOG="$WORK/log" JOEY64_TEST_SEQ="$WORK/seq" \
JOEY64_MEMINFO="$WORK/meminfo" "$WORK/bin/joey64" &
SUP_PID=$!
sleep 1
kill -TERM $SUP_PID
set +e
wait $SUP_PID
code=$?
set -e
[ "$code" = "0" ] || fail "SIGTERM shutdown should exit 0, got $code"
[ "$(grep -c -- '--mode=launcher' "$WORK/log")" = "1" ] || fail "launcher relaunched after SIGTERM"
echo "ok: SIGTERM shutdown"

# 6. Public CLI (item 14): --help/--version answer without a JVM; bad
# arguments and unreadable/wrong-type files exit 2; no game-data options.
mkdir -p "$WORK/share/joey64"
printf 'Joey64 for Linux, built from the KristopherTadlock fork; not an official Joey64 release\nversion: 9.9.9\ncommit: abc123\ncore: def456\n' \
    > "$WORK/share/joey64/VERSION"
printf '0\n' > "$WORK/seq"; : > "$WORK/log"
run_supervisor --help > "$WORK/help.out" || fail "--help should exit 0"
grep -q 'not an official' "$WORK/help.out" || fail "--help lacks the not-official notice"
[ ! -s "$WORK/log" ] || fail "--help started a JVM"
run_supervisor --version > "$WORK/version.out" || fail "--version should exit 0"
grep -q 'version: 9.9.9' "$WORK/version.out" || fail "--version lacks the version"
grep -q 'core: def456' "$WORK/version.out" || fail "--version lacks the core commit"
for bad in "--state=slot:1" "--cart" "--nope" "$WORK/missing.z64" "$WORK" "$WORK/notes.txt"; do
    touch "$WORK/notes.txt"
    set +e; run_supervisor "$bad" 2>/dev/null; code=$?; set -e
    [ "$code" = "2" ] || fail "argument $bad should exit 2, got $code"
done
echo "ok: --help/--version/bad arguments"

# 7. Frontend start: straight to game mode with --frontend, quit (11)
# returns 0 without the library; internal 13 -> 3, 14 -> 5, crash -> 70.
printf 'rom' > "$WORK/Game One.z64"
printf '11\n' > "$WORK/seq"; : > "$WORK/log"
run_supervisor "$WORK/Game One.z64" || fail "frontend quit should exit 0"
grep -q -- '--mode=game' "$WORK/log" || fail "frontend start did not enter game mode"
grep -q -- "--frontend=$WORK/Game One.z64" "$WORK/log" || fail "--frontend path not passed"
if grep -q -- '--mode=launcher' "$WORK/log"; then fail "frontend start opened the library"; fi
printf '13\n' > "$WORK/seq"
set +e; run_supervisor "$WORK/Game One.z64" 2>/dev/null; code=$?; set -e
[ "$code" = "3" ] || fail "not-started should exit 3, got $code"
printf '14\n' > "$WORK/seq"
set +e; run_supervisor "$WORK/Game One.z64" 2>/dev/null; code=$?; set -e
[ "$code" = "5" ] || fail "no-display should exit 5, got $code"
printf '7\n' > "$WORK/seq"
set +e; run_supervisor "$WORK/Game One.z64" 2>/dev/null; code=$?; set -e
[ "$code" = "70" ] || fail "frontend crash should exit 70, got $code"
echo "ok: frontend start + exit codes 0/3/5/70"

# 7b. Closing: what the supervisor returns after a forwarded signal, and how
# long it waits. close_run SIGNAL SEQUENCE [ARGS]: sets $code and $took (s).
close_run() {
    sig=$1; printf "$2" > "$WORK/seq"; shift 2
    : > "$WORK/log"; rm -f "$WORK/log.ready" "$WORK/log.save"
    env JOEY64_JAVA="$WORK/fake-java" XDG_CACHE_HOME="$WORK/cache" \
        XDG_CONFIG_HOME="$WORK/config" JOEY64_TEST_LOG="$WORK/log" \
        JOEY64_TEST_SEQ="$WORK/seq" JOEY64_MEMINFO="$WORK/meminfo" \
        "$WORK/bin/joey64" "$@" 2> "$WORK/close.err" &
    pid=$!
    tries=0
    while [ ! -e "$WORK/log.ready" ]; do
        tries=$((tries + 1)); [ $tries -le 200 ] || fail "the mode to close never started"
        sleep 0.1
    done
    from=$(date +%s)
    kill -"$sig" $pid
    set +e; wait $pid; code=$?; set -e
    took=$(($(date +%s) - from))
}
close_run TERM 'on-term:save\n' "$WORK/Game One.z64"
[ -s "$WORK/log.save" ] || fail "a save that takes 7 s was cut short"
[ "$code" = "0" ] || fail "a save inside the grace should exit 0, got $code"
close_run TERM 'on-term:never\n' "$WORK/Game One.z64"
[ "$code" = "137" ] || fail "a killed game should exit 137, got $code"
[ "$took" -ge 11 ] && [ "$took" -lt 15 ] || fail "killed after $took s, want about 12"
grep -q 'did not exit within 12 s' "$WORK/close.err" || fail "the kill was not reported"
close_run TERM 'on-term:7\n' "$WORK/Game One.z64"
[ "$code" = "70" ] || fail "a crash while closing should exit 70, got $code"
# The JVM's own default for the signal, and a mode switch asked for at that
# moment: neither starts anything else.
for answer in 143 10; do
    close_run TERM "on-term:$answer\n0\n"
    [ "$code" = "0" ] || fail "closing the library (exit $answer) should exit 0, got $code"
    [ "$(wc -l < "$WORK/log")" = "1" ] || fail "a mode was started after SIGTERM (exit $answer)"
done
close_run HUP 'on-term:save\n' "$WORK/Game One.z64"
[ -s "$WORK/log.save" ] && [ "$code" = "0" ] || fail "SIGHUP should save and exit 0, got $code"
# The library saves nothing but settings: it isn't waited for as a game is.
close_run TERM 'on-term:never\n'
[ "$code" = "137" ] || fail "a killed library should exit 137, got $code"
[ "$took" -ge 3 ] && [ "$took" -lt 7 ] || fail "the library was killed after $took s, want about 4"
grep -q 'launcher mode did not exit within 4 s' "$WORK/close.err" || fail "the library's kill was not reported"
echo "ok: closing waits for a slow save, kills at 12 s (the library at 4 s), tells the caller"

# 8. linux.json tier override and stale CDS cleanup.
mkdir -p "$WORK/config/joey64" "$WORK/cache/joey64"
printf '{"tier":"roomy"}' > "$WORK/config/joey64/linux.json"
printf 'MemTotal:        1048576 kB\n' > "$WORK/meminfo"
touch "$WORK/cache/joey64/joey64-1.0.0-launcher.jsa" "$WORK/cache/joey64/joey64-9.9.9-game.jsa"
printf '0\n' > "$WORK/seq"; : > "$WORK/log"
run_supervisor || fail "linux.json run should exit 0"
grep -q -- '-Xmx384m' "$WORK/log" || fail "linux.json roomy tier not used"
[ ! -e "$WORK/cache/joey64/joey64-1.0.0-launcher.jsa" ] || fail "old-version CDS not deleted"
[ -e "$WORK/cache/joey64/joey64-9.9.9-game.jsa" ] || fail "current-version CDS deleted"
rm "$WORK/config/joey64/linux.json"
echo "ok: linux.json tier + CDS cleanup"

# 8b. The class archive of a run that crashed is not kept; an older one is.
archive="$WORK/cache/joey64/joey64-9.9.9-launcher.jsa"
rm -f "$archive"
printf '7\n0\n' > "$WORK/seq"; : > "$WORK/log"
JOEY64_TEST_ARCHIVE="$archive" run_supervisor || fail "a crash, then a quit, should exit 0"
[ "$(cat "$archive")" = "0" ] || fail "the crashed run's class archive was kept"
printf '7\n0\n' > "$WORK/seq"; : > "$WORK/log"
JOEY64_TEST_ARCHIVE="$archive" run_supervisor || fail "a crash with an archive there, then a quit, should exit 0"
[ "$(cat "$archive")" = "0" ] || fail "a crash threw away an archive it had not written"
# Nor is that of a run closed by a signal: it may have been on its way up.
rm -f "$archive"
export JOEY64_TEST_ARCHIVE="$archive"
close_run TERM 'on-term:143\n'
unset JOEY64_TEST_ARCHIVE
[ "$code" = "0" ] && [ ! -e "$archive" ] || fail "the class archive of a run a signal ended was kept (exit $code)"
echo "ok: a crashed or closed run's class archive goes"

# 8c. Where the class archive comes from, and what the mode is told of it.
game="$WORK/cache/joey64/joey64-9.9.9-game.jsa"
rm -f "$archive" "$game"; echo old > "$game"
printf '10\n0\n' > "$WORK/seq"; : > "$WORK/log"
run_supervisor || fail "a run without shipped archives should exit 0"
sed -n 1p "$WORK/log" | grep -q -- "^archive=first -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=$archive " ||
    fail "the first run of a mode should write its archive into the cache"
sed -n 2p "$WORK/log" | grep -q -- "^archive= -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=$game " ||
    fail "a mode with an archive in the cache should use it and be told of none"
mkdir -p "$WORK/lib/cds"; echo shipped > "$WORK/lib/cds/joey64-launcher.jsa"; echo shipped > "$WORK/lib/cds/joey64-game.jsa"
# The JVM takes them only in the folder they were made for.
for place in "" /usr/lib/joey64; do
    if [ -n "$place" ]; then echo "$place" > "$WORK/lib/cds/place"; fi
    printf '0\n' > "$WORK/seq"; : > "$WORK/log"
    run_supervisor || fail "a run with archives for another folder should exit 0"
    grep -q -- "^archive=first -XX:+AutoCreateSharedArchive -XX:SharedArchiveFile=$archive " "$WORK/log" ||
        fail "archives for '$place' are used in $WORK"
done
(cd "$WORK" && pwd -P) > "$WORK/lib/cds/place"
printf '10\n0\n' > "$WORK/seq"; : > "$WORK/log"
run_supervisor || fail "a run with shipped archives should exit 0"
for mode in launcher game; do
    grep -- "--mode=$mode" "$WORK/log" | grep -q -- "^archive= -XX:SharedArchiveFile=[^ ]*/lib/cds/joey64-$mode.jsa " ||
        fail "the shipped $mode archive is not used"
done
if grep -q AutoCreate "$WORK/log"; then fail "a run with a shipped archive would write one"; fi
printf '0\n' > "$WORK/seq"; : > "$WORK/log"
JOEY64_MAKE_ARCHIVES="$WORK/made" run_supervisor || fail "a run that makes an archive should exit 0"
grep -q -- "^archive=make -XX:ArchiveClassesAtExit=$WORK/made/joey64-launcher.jsa " "$WORK/log" || fail "no archive is made"
if grep -q -- "SharedArchive" "$WORK/log"; then fail "an archive is made on top of another"; fi
rm -r "$WORK/lib/cds"
echo "ok: shipped, own and made class archives"

# 8d. The jars by name, in the order of their names: an archive fits no other.
mkdir -p "$WORK/lib/app"; touch "$WORK/lib/app/b.jar" "$WORK/lib/app/C.jar" "$WORK/lib/app/a.jar" "$WORK/lib/app/notes.txt"
printf '0\n' > "$WORK/seq"; : > "$WORK/log"
run_supervisor || fail "a run with jars should exit 0"
grep -q -- "-cp [^ :]*/lib/app/C.jar:[^ :]*/lib/app/a.jar:[^ :]*/lib/app/b.jar com" "$WORK/log" || fail "the classpath is not the jars by name"
rm -r "$WORK/lib/app"
echo "ok: classpath in order"

# 9. JOEY64_HOME, or --home over it, holds everything: the cache the JVM and the
# supervisor share, and the exit records. Nothing goes to the XDG folders.
for how in env option; do
    root="$WORK/root-$how"
    rm -rf "$WORK/cache" "$WORK/data"
    printf '10\n7\n0\n' > "$WORK/seq"; : > "$WORK/log"
    if [ $how = env ]; then
        JOEY64_HOME="$root" JOEY64_TEST_PROGRESS=4242 JOEY64_TEST_SESSION=play.log run_supervisor ||
            fail "a run under JOEY64_HOME should exit 0"
    else
        JOEY64_HOME="$WORK/other" JOEY64_TEST_PROGRESS=4242 JOEY64_TEST_SESSION=play.log run_supervisor --home "$root" ||
            fail "a run with --home should exit 0"
        [ ! -e "$WORK/other" ] || fail "JOEY64_HOME was used over --home"
    fi
    grep -q '"framesDrawn":4242' "$root/cache/run/result.json" || fail "$how: the game's progress was not found"
    grep -q 'play.log' "$root/files/logs/exits.json" || fail "$how: the exit record does not name the session's log"
    grep -q -- "-Djava.io.tmpdir=$root/cache/tmp" "$WORK/log" || fail "$how: temporary files elsewhere"
    [ ! -e "$WORK/cache" ] && [ ! -e "$WORK/data" ] || fail "$how: something was written outside the root"
done
echo "ok: one root for JOEY64_HOME and --home"

echo "joey64_run_test: all passed"
