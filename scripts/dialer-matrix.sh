#!/usr/bin/env bash
set -euo pipefail
out="$RUNNER_TEMP"
package=com.authorityclosers.salesxray
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
image="system-images;android-$API;google_apis;x86_64"
mkdir -p "$out"
set +o pipefail
yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" --install emulator platform-tools "$image" >/dev/null
set -o pipefail
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd -n pictures -k "$image" -d pixel_6 --force -p "$ANDROID_AVD_HOME/pictures.avd" >/dev/null
"$sdk/emulator/emulator" -avd pictures -timezone Asia/Kolkata -no-window -no-snapshot -no-boot-anim -gpu off -feature -Vulkan -no-audio -camera-back none -camera-front none -memory 3072 >"$out/emulator.txt" 2>&1 &
export PATH="$sdk/platform-tools:$PATH"
booted=0
for _ in $(seq 1 100); do
  if [ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)" = 1 ]; then booted=1; break; fi
  sleep 5
done
[ "$booted" = 1 ] || { tail -60 "$out/emulator.txt"; exit 1; }
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

adb shell svc wifi disable
adb shell svc data disable
adb shell wm size "$SIZE"
adb shell wm density "$DPI"
adb shell settings put system font_scale "$FONT"
adb shell cmd uimode night "$NIGHT"
sleep 3
mkdir real-screens
adb install proof/universal.apk
adb install android/app/build/outputs/apk/androidTest/play/debug/app-play-debug-androidTest.apk
adb shell dumpsys package "$package" | sed -n '/requested permissions:/,/install permissions:/p' > real-screens/permissions.txt
result=real-screens/journey.txt
status=0
timeout 420 adb shell am instrument -w -e class "$package.ScreenMatrixTest#journey" \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$result" || status=$?
adb pull "/sdcard/Android/data/$package/files/real-screens/." real-screens/
test "$status" = 0 || status=1
grep -q '^OK (1 test)' "$result" || status=1

if [ -s device/demo.apk ]; then
  adb install device/demo.apk
  adb install device/test.apk
  timeout 420 adb shell am instrument -w "$package.demo.test/$package.ScreenRunner" | tee real-screens/device.txt || status=$?
  mkdir real-screens/demo
  adb pull "/sdcard/Android/data/$package.demo/files/real-screens/." real-screens/demo/
  test "$status" = 0
  grep -q '^OK (1 test)' real-screens/device.txt
fi
exit "$status"
