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
    sed -n '/^Call graph/,/^Total number/p' "/tmp/$process.txt" 2> /dev/null | sed -E 's/ +\[0x[0-9a-f,x. ]*\]$//' | head -60 | cut -c1-150
  done
}

# Indexing files and analysing pictures would take half of the Mac.
sudo mdutil -a -i off > /dev/null 2>&1 || true
for job in mediaanalysisd photoanalysisd; do launchctl bootout "gui/$UID/com.apple.$job" 2> /dev/null || true; done
echo "$(now) starting $device"
id=$(python3 scripts/pick-simulator.py "$device") || exit 1
xcrun simctl boot "$id" 2> /dev/null || true
xcrun simctl bootstatus "$id" -b > /dev/null
echo "$(now) booted"
for job in $(xcrun simctl spawn "$id" launchctl list 2> /dev/null | awk '/mediaanalysisd|photoanalysisd|AegirPoster|chronod|searchd|suggestd/ { print $3 }'); do
  xcrun simctl spawn "$id" launchctl bootout "system/$job" 2> /dev/null && echo "stopped $job" || true
done
# A fresh simulator is busy with itself for minutes, and the tests time out meanwhile.
for _ in $(seq 60); do
  load=$(sysctl -n vm.loadavg | awk '{ print int($2) }')
  [ "$load" -lt 25 ] && break
  sleep 10
done
echo "$(now) settled, load $(sysctl -n vm.loadavg)"
# No video of the screen: making it takes half of the Mac. Failures have pictures of their own.
python3 - build/dd/Build/Products/*.xctestrun <<'PY'
import plistlib, sys
with open(sys.argv[1], "rb") as f: run = plistlib.load(f)
targets = [t for c in run["TestConfigurations"] for t in c["TestTargets"]] if "TestConfigurations" in run else [v for k, v in run.items() if not k.startswith("__")]
for target in targets: target.update(PreferredScreenCaptureFormat="screenshots", SystemAttachmentLifetime="keepNever", UserAttachmentLifetime="keepNever")
with open(sys.argv[1], "wb") as f: plistlib.dump(run, f)
PY

attempt() {
  rm -rf "build/$name.xcresult"
  xcodebuild test-without-building -xctestrun "$(ls build/dd/Build/Products/*.xctestrun)" -destination "id=$id" \
    -parallel-testing-enabled NO -collect-test-diagnostics never \
    -test-timeouts-enabled YES -default-test-execution-time-allowance 600 -maximum-test-execution-time-allowance 600 \
    -resultBundlePath "build/$name.xcresult" "$@" > "$log" 2>&1 &
  run=$!
  end=$((SECONDS + minutes * 60)) said=$SECONDS changed=$SECONDS looks=0 looked=0 before="" ended=""
  while kill -0 $run 2> /dev/null; do
    sleep 3
    last=$(tail -1 "$log" | cut -c1-170)
    if [ "$last" != "$before" ]; then changed=$SECONDS before=$last; fi
    if [ $((SECONDS - changed)) -ge 20 ] && [ $((SECONDS - looked)) -ge 60 ] && [ $looks -lt 6 ] && pgrep -x Comicly > /dev/null; then looks=$((looks + 1)); look; looked=$SECONDS; fi
    if [ $((SECONDS - said)) -ge 60 ]; then
      said=$SECONDS
      echo "$(now) $last  | $(ps -Ao pcpu=,comm= | sort -rn 2> /dev/null | head -3 | awk '{ n = split($0, p, "/"); print $1 "% " p[n] }' | tr '\n' ' ')"
    fi
    # Too long, or stuck: after a failure xcodebuild sometimes waits for ever.
    if [ -z "$ended" ] && { [ $SECONDS -ge $end ] || [ $((SECONDS - changed)) -ge 420 ]; }; then ended=$SECONDS; echo "$(now) ending it"; look; kill -INT $run; fi
    if [ -n "$ended" ] && [ $SECONDS -ge $((ended + 120)) ]; then kill -9 $run; fi
  done
  wait $run; status=$?
  [ -z "$ended" ] || status=1
}
attempt "$@"
# The simulator wasn't up to it: no test has run yet. It may be stuck, so it starts anew.
if [ $status != 0 ] && { grep -q 'failed to initialize for UI testing' "$log" || ! grep -qaE "Test Case '|◇ Test " "$log"; }; then
  echo "$(now) no test started, once more"
  xcrun simctl shutdown "$id" 2> /dev/null || true
  xcrun simctl boot "$id" 2> /dev/null || true
  xcrun simctl bootstatus "$id" -b > /dev/null
  attempt "$@"
fi
# The simulator couldn't end the app of the test before. xcodebuild runs that test again, but still counts it as failed.
problems=$(grep -a 'error: -\[' "$log" || true)
if [ $status != 0 ] && [ -n "$problems" ] && ! grep -qv 'Failed to terminate' <<< "$problems"; then echo "$(now) the app before wouldn't end, once more"; attempt "$@"; fi

echo "$(now) done, $status"
grep -aE "error:|✘|failed|passed \(|Executed|Test run with|\*\* |Fatal|MEASURED|recorded an issue|^TREE|^AUDIT" "$log" | grep -v '^    ' | cut -c1-600 | tail -300
if [ $status != 0 ]; then
  # What the UI tests did just before each failure, and how the log ends.
  grep -aB 45 'error: -\[' "$log" | grep -E '^ +t = |error: -\[' | cut -c1-200 | tail -200
  echo "The end of the log:"; tail -40 "$log" | cut -c1-400
fi
exit $status
