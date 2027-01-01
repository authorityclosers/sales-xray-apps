#!/usr/bin/env bash
set -euo pipefail
out="$RUNNER_TEMP"
package=com.authorityclosers.salesxray
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
image='system-images;android-34;google_apis;x86_64'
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
adb shell wm size 1080x2400
adb shell wm density 440
adb shell settings put system font_scale 1.0
adb shell cmd uimode night no
adb shell settings put global sysui_demo_allowed 1
demo() {
  adb shell am broadcast -a com.android.systemui.demo -e command "$@" >/dev/null
}
demo enter
demo clock -e hhmm 1000
demo battery -e level 100 -e plugged false
demo notifications -e visible false
demo network -e wifi show -e level 4
adb install proof/universal.apk
adb install android/app/build/outputs/apk/androidTest/play/debug/app-play-debug-androidTest.apk

# Keep the original frames even on a partial journey.
mkdir real-screens
adb logcat -c
result="$out/pictures.txt"
status=0
timeout 360 adb shell am instrument -w -e class "$package.DialerUpdateTest#pictures" \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$result" || status=$?
adb logcat -d -s DialerPictures:I
adb pull "/sdcard/Android/data/$package/files/real-screens/." real-screens/
test "$status" = 0
grep -q '^OK (1 test)' "$result"
test "$(find real-screens -name '*.png' | wc -l)" = 10
