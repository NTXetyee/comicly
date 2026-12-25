#!/usr/bin/env bash
# Runs tests on a simulator: run-tests.sh "iPad mini (6th generation)" <name> <minutes> <xcodebuild argument>...
#
# The log shows how far it is every minute. When nothing happens for a while, it shows what the app and the test are
# doing at that moment. After <minutes> the run is ended, so that its pictures and what it found aren't lost.
set -uo pipefail
cd "$(dirname "$0")/.."
device=$1 name=$2 minutes=$3; shift 3
log=$name.log

now() { date -u +%H:%M:%S; }

look() {
  for process in Comicly ComiclyUITests-Runner; do
    pid=$(pgrep -x "$process" | tail -1) || true
    [ -n "$pid" ] || continue
    echo "LOOK $(now) $process"
    sudo sample "$pid" 2 -file "/tmp/$process.txt" > /dev/null 2>&1 || true
    sed -n '/^Call graph/,/^Total number/p' "/tmp/$process.txt" 2> /dev/null | sed -E 's/ +\[0x[0-9a-f,x. ]*\]$//' | head -160 | cut -c1-190
  done
}

echo "$(now) starting $device"
id=$(python3 scripts/pick-simulator.py "$device") || exit 1
xcrun simctl boot "$id" 2> /dev/null || true
xcrun simctl bootstatus "$id" -b > /dev/null
echo "$(now) booted"

xcodebuild test-without-building -xctestrun "$(ls build/dd/Build/Products/*.xctestrun)" -destination "id=$id" \
  -parallel-testing-enabled NO -test-timeouts-enabled YES -default-test-execution-time-allowance 600 -maximum-test-execution-time-allowance 600 \
  -resultBundlePath "build/$name.xcresult" "$@" > "$log" 2>&1 &
run=$!
end=$((SECONDS + minutes * 60)) said=0 quiet=0 looks=0 before="" ended=""
while kill -0 $run 2> /dev/null; do
  sleep 5
  last=$(tail -1 "$log" | cut -c1-170)
  if [ "$last" = "$before" ]; then quiet=$((quiet + 5)); else quiet=0 before=$last; fi
  if [ $quiet = 40 ] && [ $looks -lt 8 ] && pgrep -x Comicly > /dev/null; then looks=$((looks + 1)); look; fi
  if [ $((SECONDS - said)) -ge 60 ]; then
    said=$SECONDS
    echo "$(now) $last  | $(ps -Ao pcpu=,comm= | sort -rn | head -3 | awk '{ n = split($0, p, "/"); print $1 "% " p[n] }' | tr '\n' ' ')"
  fi
  if [ $SECONDS -ge $end ] && [ -z "$ended" ]; then ended=yes; echo "$(now) ending it after $minutes minutes"; look; kill -INT $run; fi
  if [ $SECONDS -ge $((end + 120)) ]; then kill -9 $run; fi
done
wait $run; status=$?
[ -z "$ended" ] || status=1

echo "$(now) done, $status"
grep -aE "error:|✘|failed|passed \(|Executed|\*\* |Fatal|MEASURED|recorded an issue|^TREE" "$log" | grep -v '^    ' | cut -c1-600 | tail -300
if [ $status != 0 ]; then
  # What the UI tests did just before each failure, and how the log ends.
  grep -aB 45 'error: -\[' "$log" | grep -E '^ +t = |error: -\[' | cut -c1-200 | tail -200
  echo "The end of the log:"; tail -40 "$log" | cut -c1-400
fi
exit $status
