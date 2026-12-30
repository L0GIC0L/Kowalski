#!/usr/bin/env bash
# Runs the tests that need a real Android, then starts the release build. For .github/workflows/emulator.yml.
set -uo pipefail
cd "$(dirname "$0")/.."
OUT=qa-output APP=io.github.l0gic0l.kowalski
mkdir -p $OUT
# "Pixel Launcher isn't responding" on a slow machine would lie over the app. Crashes are found in the log all the same.
adb shell settings put global hide_error_dialogs 1
adb logcat -c || true
./gradlew connectedDebugAndroidTest --console=plain | tee $OUT/tests.txt
result=${PIPESTATUS[0]}
adb logcat -d >$OUT/log.txt
# Only what the app itself says, as the emulator's other apps are loud.
grep -E ' [IWEF] (App|Session|PhoneTest|Studio|Maker|Host|Kit|YouTube|Mic|Finder|Guest|Posts|Keeper|Backstage|Crash|TestRunner|AndroidRuntime) *:' $OUT/log.txt | grep -vE '\sW YouTube' | tail -n 250
# What failed and why, last, where it is found at once.
find app/build/outputs/androidTest-results -name '*.xml' -exec grep -hE -A 40 '<testcase|<failure' {} + | cut -c1-600 | head -n 200
cp -r app/build/reports/androidTests $OUT/ 2>/dev/null
[ "$result" = 0 ] || exit "$result"

# R8 shrinks the build that people install. What it breaks never shows in the debug one.
adb uninstall $APP >/dev/null 2>&1
adb install -r -g app/build/outputs/apk/release/app-x86_64-release.apk || exit 1
adb logcat -c
adb shell am start -W -n $APP/com.l0gic0l.kowalski.MainActivity
sleep 12
adb exec-out screencap -p >$OUT/start.png
adb shell pidof $APP >/dev/null && ! adb logcat -d | grep -A 30 'FATAL EXCEPTION' || { echo "::error::The release build does not stay open"; exit 1; }
echo "The release build runs"

# One copy of it hosts a show, and another joins. That goes through all that two phones use to find and to understand each other.
GUEST=$APP.guest
adb install -r -g guest.apk || exit 1
screen() { adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml; }
# Taps what has the words $1 on it, once it is there.
tap() {
  for _ in $(seq 20); do
    at=$(screen | grep -oP "text=\"($1)\"[^>]*bounds=\"\[\K[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+" | head -n 1 | tr '][,' '   ')
    if [ -n "$at" ]; then read -r a b c d <<<"$at"; adb shell input tap $(((a + c) / 2)) $(((b + d) / 2)); return; fi
    sleep 1
  done
  echo "::error::There is no '$1' on the screen"; screen | grep -oP 'text="\K[^"]+'; adb exec-out screencap -p >$OUT/missing.png; adb logcat -d | grep -E ' (App|Host|Finder|Guest|Session|Crash|NsdService) *:| E AndroidRuntime *:' | tail -n 60; exit 1
}
sees() { for _ in $(seq 20); do screen | grep -q "$1" && return; sleep 1; done; return 1; }
# Closes the page that asks for a name. The stage also says "Your name", so only without the rest of the stage is it that page.
# While it is just sliding in it may not hear BACK.
unname() {
  sees "Your name" || return 0
  for _ in 1 2 3 4 5; do
    ui=$(screen)
    grep -q "Host a show" <<<"$ui" && return
    grep -q "Your name" <<<"$ui" && adb shell input keyevent BACK
    sleep 2
  done
}
adb shell am start -W -n $APP/com.l0gic0l.kowalski.MainActivity
# The first start asks for a name.
unname
tap "Host a show"
sees "Code to join" || { echo "::error::No show was opened"; exit 1; }
code=$(screen | grep -oP 'text="\K[A-Z0-9]{3} [A-Z0-9]{4}(?=")' | tr -d ' ')
echo "The code is $code"

adb shell am start -W -n $GUEST/com.l0gic0l.kowalski.MainActivity
unname
echo "Joining from the list"
tap "Skipper's show|Skipper&apos;s show"
sees "2 of 8 players" || { echo "::error::Joining from the list failed"; tap "2 of 8 players"; }
adb exec-out screencap -p >$OUT/joined.png
adb shell am force-stop $GUEST
sleep 2
echo "Joining with the code"
adb shell am start -W -a android.intent.action.VIEW -d "kowalski://join/$code" -p $GUEST
sees "2 of 8 players" || { echo "::error::Joining with the code failed"; tap "2 of 8 players"; }
echo "One copy of the release build joined the other"

# Whatever somebody taps, the app must not fall over. Each run taps other things, and the seed is printed to do it again.
# No keys of the system, and what is only slow does not count, as the emulator is.
SEED=${GITHUB_RUN_NUMBER:-1}
adb shell am force-stop $GUEST
for turn in 1 2; do
  echo "Random taps with the seed $SEED$turn"
  adb logcat -c
  adb shell am start -W -n $APP/com.l0gic0l.kowalski.MainActivity >/dev/null
  adb shell monkey -p $APP -s $SEED$turn --pct-syskeys 0 --pct-appswitch 2 --pct-anyevent 0 --throttle 60 --ignore-timeouts --ignore-security-exceptions 4000 >$OUT/monkey$turn.txt 2>&1
  code=$?
  tail -n 3 $OUT/monkey$turn.txt
  if [ $code != 0 ] || grep -q "// CRASH: $APP" $OUT/monkey$turn.txt || adb logcat -d | grep -A 3 'FATAL EXCEPTION' | grep -q "$APP"; then
    echo "::error::Random taps brought the app down"
    grep -A 40 '// CRASH' $OUT/monkey$turn.txt | head -n 60; adb logcat -d | grep -A 40 'FATAL EXCEPTION' | head -n 60
    adb exec-out screencap -p >$OUT/monkey.png
    exit 1
  fi
  # From the first page the next time.
  adb shell am force-stop $APP
done
echo "Random taps did no harm"
