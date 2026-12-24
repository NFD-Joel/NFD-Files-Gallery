#!/usr/bin/env bash
set -uo pipefail
APP=com.xaytag.files
curl -sfL -o alt.apk https://github.com/NFD-Joel/NFD-Files-Gallery/releases/download/v0.6.33/NFD-Files-Gallery-0.6.33.apk
ls -l alt.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set $APP MANAGE_EXTERNAL_STORAGE allow
adb shell am instrument -w -e seed yes -e class com.xaytag.app.PerfSeed $APP.test/androidx.test.runner.AndroidJUnitRunner
mkdir -p shots; adb shell settings put global hide_error_dialogs 1; adb shell am force-stop com.android.launcher3; adb shell input keyevent BACK
measure() {
  adb uninstall $APP > /dev/null; adb install "$2" > /dev/null
  adb shell appops set --uid $APP MANAGE_EXTERNAL_STORAGE allow; adb shell appops get $APP MANAGE_EXTERNAL_STORAGE
  adb shell cmd package compile -m speed-profile -f $APP > /dev/null
  adb shell am start -W -a android.intent.action.MAIN -n $APP/com.xaytag.app.GalleryLauncher > /dev/null; sleep 12
  for i in 1 2 3 4 5 6 7; do
    adb shell am force-stop $APP; sleep 1
    echo "$1 $(adb shell am start -W -a android.intent.action.MAIN -n $APP/com.xaytag.app.GalleryLauncher | tr -d '\r' | grep TotalTime)"
    sleep 3
  done
  for i in 1 2 3 4 5 6 7 8; do adb shell input swipe 500 1800 500 500 180; sleep 0.4; done
  adb exec-out screencap -p > shots/$1.png
  for round in 1 2; do
    adb shell dumpsys gfxinfo $APP reset > /dev/null
    for i in 1 2 3 4 5 6 7 8; do adb shell input swipe 500 700 500 1900 180; sleep 0.4; done
    for i in 1 2 3 4 5 6 7 8; do adb shell input swipe 500 1800 500 500 180; sleep 0.4; done
    adb shell dumpsys gfxinfo $APP | tr -d '\r' | grep -E 'Janky frames:|50th percentile|90th percentile' | head -3 | sed "s/^/$1 /"
  done
}
NEU=$(ls app/build/outputs/apk/release/*.apk)
for r in 1 2 3; do adb shell input keyevent BACK; measure ALT alt.apk; measure NEU "$NEU"; done | sed 's/^/PERF /'
adb exec-out screencap -p > shots/99.png
