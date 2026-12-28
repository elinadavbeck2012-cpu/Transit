#!/usr/bin/env bash
# Runs the on-device tests in an emulator and collects screenshots.
# Usage: .github/emulator-test.sh <api level> [extra emulator flags]
set -euo pipefail
api=$1; shift
sdk=$ANDROID_HOME
# The tools disagree on the default folder when XDG_CONFIG_HOME is set, as it is on GitHub.
export ANDROID_AVD_HOME=$HOME/.android/avd
mkdir -p "$ANDROID_AVD_HOME" screenshots
image="system-images;android-$api;google_apis;x86_64"
[ -e /dev/kvm ] && sudo chmod 666 /dev/kvm
set +o pipefail
yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" "$image" emulator platform-tools >/dev/null
set -o pipefail
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force -n transit -k "$image" -d pixel_5
df -h "$HOME" | tail -1
# The emulator's own software renderer (SwiftShader) draws no letters or icons on the map: maplibre-native issue 3648.
# Mesa does, so the emulator draws through it as if it were the computer's graphics card.
sudo apt-get update -q >/dev/null
sudo apt-get install -y -q xvfb libgl1-mesa-dri libegl1 libgles2 libgl1 libglx-mesa0 >/dev/null
Xvfb :7 -screen 0 1280x1024x24 +extension GLX >/dev/null 2>&1 &
sleep 2
DISPLAY=:7 LIBGL_ALWAYS_SOFTWARE=1 "$sdk/emulator/emulator" -avd transit -no-window -no-audio -no-boot-anim -no-snapshot -gpu host -memory 3072 "$@" >/tmp/emulator.log 2>&1 &
emulator=$!
sleep 10
grep -E "gles_mode|Graphics Adapter" /tmp/emulator.log || true
kill -0 $emulator || { cat /tmp/emulator.log; exit 1; }
adb="$sdk/platform-tools/adb"
timeout 300 "$adb" wait-for-device
timeout 600 bash -c "until [ \"\$($adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')\" = 1 ]; do sleep 3; done"
"$adb" shell settings put global window_animation_scale 0
"$adb" shell settings put global transition_animation_scale 0
"$adb" shell settings put global animator_duration_scale 0
# Tel Aviv Savidor station: a public place, not anyone's home.
(while sleep 2; do "$adb" emu geo fix 34.7981 32.0838 >/dev/null 2>&1 || break; done) &
"$adb" install -r app/build/outputs/apk/debug/app-debug.apk
"$adb" install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
mkdir -p screenshots
"$adb" shell am instrument -w app.transitil.test/androidx.test.runner.AndroidJUnitRunner | tee screenshots/result.txt
"$adb" pull /sdcard/Android/data/app.transitil/files/screens screenshots/ || true
"$adb" logcat -d -b crash > screenshots/crash.txt || true
"$adb" logcat -d | grep -E "Mbgl|AndroidRuntime" > screenshots/map-log.txt || true

# The shrunk release build: opens, finds a stop, and updates in place.
release_ok=1
if [ -f release-1.apk ]; then
  "$adb" uninstall app.transitil.test >/dev/null; "$adb" uninstall app.transitil >/dev/null
  "$adb" logcat -b crash -c
  # A failed test may leave the notifications open, over everything below.
  "$adb" shell cmd statusbar collapse || true
  # Version 1 finds version 2 on a local server, downloads it and installs it, as a real update does.
  mkdir -p update && cp release-2.apk update/
  .github/app-manifest.sh update/release-2.apk 2 9.9.9 > update/app.json
  python3 -m http.server 8000 --directory update >screenshots/update-server.txt 2>&1 &
  server=$!
  "$adb" install -r release-1.apk
  "$adb" shell appops set app.transitil REQUEST_INSTALL_PACKAGES allow
  "$adb" shell pm grant app.transitil android.permission.ACCESS_COARSE_LOCATION
  "$adb" shell pm grant app.transitil android.permission.ACCESS_FINE_LOCATION
  for code in 1 2; do
    "$adb" shell am start -W -n app.transitil/.MainActivity
    sleep 15
    "$adb" exec-out screencap -p > "screenshots/release-$code.png"
    "$adb" shell uiautomator dump /sdcard/ui.xml >/dev/null
    "$adb" shell cat /sdcard/ui.xml > "screenshots/release-$code.xml"
    "$adb" shell dumpsys package app.transitil > "screenshots/release-$code.txt"
    grep -q "לאן נוסעים" "screenshots/release-$code.xml" || release_ok=0
    grep -q "versionCode=$code " "screenshots/release-$code.txt" || release_ok=0
    if [ "$code" = 1 ]; then
      # A favourite of version 1 must still be there in version 2.
      python3 .github/tap.py "$adb" "הוספה למועדפים.*" 60 || release_ok=0
      python3 .github/tap.py "$adb" "עדכון האפליקציה" 30 || release_ok=0
      sleep 5
      "$adb" exec-out screencap -p > screenshots/update-question.png
      python3 .github/tap.py "$adb" "(?i)install|update" 60 || release_ok=0
      timeout 90 bash -c "until '$adb' shell dumpsys package app.transitil | grep -q 'versionCode=2 '; do sleep 2; done" || release_ok=0
      "$adb" exec-out screencap -p > screenshots/update-done.png
    fi
    if [ "$code" = 2 ]; then
      python3 .github/tap.py "$adb" "מועדפים" 30 || release_ok=0
      sleep 3
      "$adb" exec-out screencap -p > screenshots/update-favorites.png
      "$adb" shell uiautomator dump /sdcard/ui.xml >/dev/null
      "$adb" shell cat /sdcard/ui.xml | grep -q "הסרה מהמועדפים" || { echo "favourite lost in the update" | tee -a screenshots/result.txt; release_ok=0; }
    fi
    "$adb" shell input keyevent KEYCODE_HOME
  done
  kill $server || true
  "$adb" logcat -d -b crash > screenshots/release-crash.txt
  grep -q "app.transitil" screenshots/release-crash.txt && release_ok=0
  echo "release build ok: $release_ok" | tee -a screenshots/result.txt
fi
"$adb" emu kill || true
grep -q "^OK (" screenshots/result.txt && [ "$release_ok" = 1 ]
