#!/bin/sh
# Supervisor test (design Testing/Host): tier from a fake /proc/meminfo,
# second instance refused, exit codes 0/10/11 and a signal mapped.
# Usage: joey64_run_test.sh <path-to-joey64-binary>
set -eu
BIN="$1"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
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
echo "$@" >> "$JOEY64_TEST_LOG"
code=$(head -n 1 "$JOEY64_TEST_SEQ")
tail -n +2 "$JOEY64_TEST_SEQ" > "$JOEY64_TEST_SEQ.tmp"
mv "$JOEY64_TEST_SEQ.tmp" "$JOEY64_TEST_SEQ"
if [ "$code" = "sig" ]; then kill -TERM $$; fi
exit "$code"
EOF
chmod +x "$WORK/fake-java"

run_supervisor() {
    JOEY64_JAVA="$WORK/fake-java" \
    XDG_CACHE_HOME="$WORK/cache" \
    JOEY64_TEST_LOG="$WORK/log" \
    JOEY64_TEST_SEQ="$WORK/seq" \
    JOEY64_MEMINFO="$WORK/meminfo" \
        "$WORK/bin/joey64"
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

# 3. Crash exit code stops the supervisor non-zero, no restart.
printf '7\n0\n' > "$WORK/seq"
: > "$WORK/log"
if run_supervisor; then fail "crash exit should stop non-zero"; fi
[ "$(wc -l < "$WORK/log")" = "1" ] || fail "crash should not restart"
echo "ok: crash stops"

# 4. Signal death stops the supervisor non-zero.
printf 'sig\n' > "$WORK/seq"
: > "$WORK/log"
if run_supervisor; then fail "signal death should stop non-zero"; fi
echo "ok: signal stops"

# 5. Second instance refused while the lock is held.
printf '0\n' > "$WORK/seq"
mkdir -p "$WORK/cache/joey64/run"
# Hold the lock from a background process.
python3 -c "
import fcntl, time, sys
f = open(sys.argv[1], 'w')
fcntl.flock(f, fcntl.LOCK_EX)
print('locked', flush=True)
time.sleep(10)
" "$WORK/cache/joey64/run/joey64.lock" > "$WORK/lock.out" &
LOCK_PID=$!
sleep 1
set +e
run_supervisor 2> "$WORK/second.err"
code=$?
set -e
kill $LOCK_PID 2>/dev/null || true
[ "$code" = "4" ] || fail "second instance should exit 4, got $code"
grep -q 'already running' "$WORK/second.err" || fail "second instance message missing"
echo "ok: second instance refused"

echo "joey64_run_test: all passed"
