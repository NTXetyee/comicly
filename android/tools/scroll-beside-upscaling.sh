#!/usr/bin/env bash
# Measures scrolling and page turns beside upscaling on a phone (ScrollBesideUpscalingTest).
# Usage: scroll-beside-upscaling.sh <adb serial> <folder with the app's and the test's APK>
# Build them with -Pcomicly.suffix=.measure: they then install beside the real app and leave it alone.
# The phone must be unlocked and lie still for about two minutes. Needs Python for reading the screen.
set -uo pipefail
export MSYS_NO_PATHCONV=1 PYTHONIOENCODING=utf-8 ANDROID_SERIAL=$1
APKS=$2; APP=app.comicly.measure
adb shell 'dumpsys window' 2>/dev/null | grep -q 'isKeyguardShowing=true' && { echo "The phone is locked"; exit 1; }
for a in "$APKS"/*.apk; do adb install -r -t "$a" >/dev/null || { echo "Can't install $a"; exit 1; }; done
adb logcat -c
adb shell am instrument -w -e class app.comicly.ScrollBesideUpscalingTest#scrolling_and_turning -e measure true $APP.test/app.comicly.ComiclyTestRunner >"$APKS/run.txt" 2>&1 &
run=$!

# Taps the first thing on the screen with this text; tries for a while.
tap() {
  for _ in 1 2 3 4 5 6 7 8; do
    at=$(adb exec-out uiautomator dump /dev/tty 2>/dev/null | python -c "
import re,sys
want=sys.argv[1].lower(); best=None
for n in re.findall(r'<node [^>]*>', sys.stdin.buffer.read().decode('utf-8','replace')):
    v=dict(re.findall(r'([\w-]+)=\"([^\"]*)\"', n)); t=(v.get('text') or v.get('content-desc') or '').lower()
    if want in t and v.get('package')=='$APP' and (best is None or len(t)<best[0]): best=(len(t),v['bounds'])
if best:
    a=list(map(int,re.findall(r'\d+',best[1]))); print((a[0]+a[2])//2,(a[1]+a[3])//2)" "$1")
    [ -n "$at" ] && { adb shell input tap $at; sleep 0.7; return 0; }
    sleep 0.5
  done
  echo "Not on the screen: $1"; return 1
}
said() { for _ in $(seq 1 "$2"); do adb logcat -d -s ScrollBeside | grep -q "$1" && return 0; kill -0 $run 2>/dev/null || return 1; sleep 1; done; return 1; }

said "Waiting for strip" 40 && tap "Skip" && tap "Later" && tap "Later" && tap "Later" && tap "Browse sources" && tap "Demo" && sleep 1.5 &&
  tap "The Hidden Blade" && tap "Start reading" && sleep 1.5 && tap "Reader settings" && tap "Long strip" && adb shell input keyevent BACK && sleep 1 &&
  adb shell touch /sdcard/Android/data/$APP/files/go-strip
# The bars may be hidden by the scrolling, or not: a tap in the middle changes that.
said "Waiting for turns" 110 && { sleep 1; tap "Reader settings" || { adb shell input tap 720 1560; sleep 1; tap "Reader settings"; } && tap "Left to right" && adb shell input keyevent BACK && sleep 1 &&
  adb shell touch /sdcard/Android/data/$APP/files/go-turns; }
said "Done turns" 90
wait $run
grep -E '^OK|Error|Exception|FAIL' "$APKS/run.txt" | head -3 | cut -c1-300
adb logcat -d -s ScrollBeside | grep -oE 'ScrollBeside: (strip|turns),.*' | cut -d' ' -f2- | tee "$APKS/result.txt"
adb shell input keyevent HOME
