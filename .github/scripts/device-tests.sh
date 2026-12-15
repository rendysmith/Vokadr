#!/usr/bin/env bash
# Installs the app and its scenario tests on the running emulator and collects results.
set -u
OUT=device-out
mkdir -p "$OUT"
adb wait-for-device
# Emulator noise: never let system "isn't responding" dialogs cover the screenshots.
adb shell settings put global hide_error_dialogs 1 || true
adb shell input keyevent KEYCODE_HOME || true
adb install -r -t apks/debug/*.apk
adb install -r -t apks/androidTest/debug/*.apk
adb shell rm -rf /data/local/tmp/vokadr-screens
adb logcat -c
adb logcat -v time > "$OUT/logcat.txt" 2>&1 &
LOGCAT=$!
adb shell am instrument -w -e class app.vokadr.editor.EditorScenariosTest \
  app.vokadr.editor.test/androidx.test.runner.AndroidJUnitRunner > "$OUT/instrument.txt" 2>&1 || true
sleep 2
kill "$LOGCAT" 2>/dev/null || true
adb pull /data/local/tmp/vokadr-screens "$OUT/screens" > /dev/null 2>&1 || true
grep -E "VokadrTest|/Vokadr|AndroidRuntime|ExoPlayerImplInternal|VideoFrameProcess|TestRunner" "$OUT/logcat.txt" > "$OUT/vokadr-log.txt" || true
{
  echo '```'
  grep -E "^(OK|FAILURES|Tests run|[0-9]+\) )|AssertionError|Exception:" "$OUT/instrument.txt" | head -60
  echo '```'
} > "$OUT/summary.md"
cat "$OUT/summary.md"
# Failures are reported by a later step, after the artifacts are published.
exit 0
