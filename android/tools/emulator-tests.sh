#!/usr/bin/env bash
# Runs the instrumented tests on the emulator that is up, without Gradle: installs the APKs built
# earlier, runs them and fetches the screenshots the tests took.
# Usage: emulator-tests.sh <apk dir> <out dir> <WxH> <density> [am instrument options, such as "-e class a,b"]
set -uo pipefail
APKS=$1; OUT=$2; SIZE=$3; DENSITY=$4; TESTS=${5:-}
APP=app.comicly
RUNNER=$APP.test/$APP.ComiclyTestRunner
DEVICE_DIR=/sdcard/Android/data/$APP/files/shots
mkdir -p "$OUT/shots"

# On a slow emulator the launcher hangs now and then, and "isn't responding" would cover the app for good.
# Before the new size: Android reads it when the screen changes.
adb shell settings put global hide_error_dialogs 1
adb shell wm size "$SIZE"
adb shell wm density "$DENSITY"
adb shell settings put global window_animation_scale 0
# Android's own "Viewing full screen" notice waits for a tap the first time an app hides the bars.
adb shell settings put secure immersive_mode_confirmations confirmed
# No keyboard over the screenshots.
adb shell settings put secure show_ime_with_hard_keyboard 0
for apk in $(find "$APKS" -name '*.apk' | sort); do adb install -r -t "$apk" || exit 1; done

adb logcat -c || true
read -ra args <<<"$TESTS"
timeout 1500 adb shell am instrument -w "${args[@]}" "$RUNNER" 2>&1 | tee "$OUT/tests.txt"
adb pull "$DEVICE_DIR/." "$OUT/shots" || true
adb logcat -d -b crash >"$OUT/crash.txt" || true
adb logcat -d >"$OUT/logcat.txt" || true
# How close upscaling comes to the reference pictures, and how long it took.
grep -E ' (UpscaleOutput|Upscale|Walkthrough) *:|Displayed app\.comicly' "$OUT/logcat.txt" | cut -c1-400 || true

if grep 'ANR in app\.comicly' "$OUT/logcat.txt"; then
  echo "::error::Comicly stopped responding"
  grep -A25 'ANR in app\.comicly' "$OUT/logcat.txt" | head -60
  exit 1
fi
# "OK (n tests)" is the only good end; a crash or a hang prints something else or nothing.
if ! grep -q '^OK (' "$OUT/tests.txt"; then
  echo "::error::instrumented tests failed"
  head -150 "$OUT/crash.txt"
  grep -E -A25 'FATAL EXCEPTION|UnsatisfiedLink|ClassNotFound|NoSuchMethod|NoSuchField|ANR in' "$OUT/logcat.txt" | head -150
  exit 1
fi
