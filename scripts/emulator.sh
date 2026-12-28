#!/usr/bin/env bash
# Runs the tests that need a real Android, then starts the release build. For .github/workflows/emulator.yml.
set -uo pipefail
cd "$(dirname "$0")/.."
OUT=qa-output APP=io.github.l0gic0l.kowalski
mkdir -p $OUT
adb logcat -c || true
./gradlew connectedDebugAndroidTest --console=plain | tee $OUT/tests.txt
result=${PIPESTATUS[0]}
adb logcat -d >$OUT/log.txt
# Only what the app itself says, as the emulator's other apps are loud.
grep -E ' [IWEF] (App|Session|PhoneTest|Studio|Maker|Host|Kit|YouTube|Mic|Finder|Posts|Keeper|Backstage|Crash|TestRunner|AndroidRuntime) *:' $OUT/log.txt | grep -vE '\sW YouTube' | tail -n 250
# What failed and why, last, where it is found at once.
find app/build/outputs/androidTest-results -name '*.xml' -exec grep -hE -A 40 '<testcase|<failure' {} + | cut -c1-600 | head -n 200
cp -r app/build/reports/androidTests $OUT/ 2>/dev/null
[ "$result" = 0 ] || exit "$result"

# R8 shrinks the build that people install. What it breaks never shows in the debug one.
adb uninstall $APP >/dev/null 2>&1
adb install -r app/build/outputs/apk/release/app-x86_64-release.apk || exit 1
adb logcat -c
adb shell am start -W -n $APP/com.l0gic0l.kowalski.MainActivity
sleep 12
adb exec-out screencap -p >$OUT/start.png
adb shell pidof $APP >/dev/null && ! adb logcat -d | grep -A 30 'FATAL EXCEPTION' || { echo "::error::The release build does not stay open"; exit 1; }
echo "The release build runs"
