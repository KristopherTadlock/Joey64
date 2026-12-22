#!/bin/bash
# hang-guard.sh SECONDS COMMAND...: runs the command; past the limit it prints every JVM's
# threads (which test is stuck, and where) and stops it, instead of the job timing out mute.
limit=$1; shift
"$@" &
pid=$!
( sleep "$limit" > /dev/null 2>&1
  echo "::error::no result after $limit s; thread dumps follow"
  for jvm in $(jps -q); do echo "== JVM $jvm: $(jps -l | grep "^$jvm ")"; jstack -l "$jvm"; done
  pkill -f GradleWorkerMain; sleep 5; kill "$pid" ) &
guard=$!
wait "$pid"; code=$?
kill "$guard" 2>/dev/null
exit "$code"
