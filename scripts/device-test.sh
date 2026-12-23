#!/usr/bin/env bash
# Installiert App und Tests auf dem Emulator, führt sie aus und holt die Bildschirmfotos.
set -uo pipefail
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell appops set com.xaytag.files MANAGE_EXTERNAL_STORAGE allow
adb logcat -c
adb shell am instrument -w com.xaytag.files.test/androidx.test.runner.AndroidJUnitRunner | tee result.txt | sed 's/^/RESULT /'
mkdir -p shots
adb pull /sdcard/Download/shots/. shots/ >/dev/null 2>&1
adb logcat -d -s AndroidRuntime:E NFD:E MediaProvider:E > shots/log.txt
sed "s/^/RESULT LOG /" shots/log.txt | head -80
cp result.txt shots/
grep -q '^OK (' result.txt
