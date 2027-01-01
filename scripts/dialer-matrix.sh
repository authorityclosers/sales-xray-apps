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
frames=real-screens
mkdir -p "$frames"
if [ "$API" = 29 ]; then
  # Test a current web platform on the older OS as well as recording the original provider.
  adb shell dumpsys webviewupdate > "$frames/original-provider.txt"
  source_url=https://android.googlesource.com/platform/external/chromium-webview/+/27ac2bdb9a1a4e55dc65bb6cdc752dbfdea3b9f4
  provider="$out/webview.apk"
  curl --max-time 150 --retry 2 -fsSL "$source_url/128.0.6613.88/x86_64/webview.apk?format=TEXT" | base64 --decode > "$provider"
  test "$(git hash-object "$provider")" = fcd919744aaba4ff5f9d30701e0f1e135cbf0ad6
  adb install -r "$provider"
  adb shell cmd webviewupdate set-webview-implementation com.android.webview > "$frames/provider-selection.txt"
fi
for attempt in 1 2 3; do
  adb shell cmd uimode night "$NIGHT"
  sleep 3
  if adb shell cmd uimode night | grep -qi "$NIGHT"; then break; fi
done
remote="/sdcard/Android/data/$package/files/real-screens"
touch "$frames/web-errors.jsonl"
adb shell wm size > "$frames/display.txt"
adb shell wm density >> "$frames/display.txt"
adb shell settings get system font_scale >> "$frames/display.txt"
adb shell cmd uimode night >> "$frames/display.txt"
adb shell dumpsys webviewupdate | head -18 > "$frames/webview.txt" || true
adb shell dumpsys connectivity | grep 'Active default network' > "$frames/network.txt" || true
status=0
test_apk=android/app/build/outputs/apk/androidTest/play/debug/app-play-debug-androidTest.apk
permissions() {
  adb shell dumpsys package "$package" | sed -n '/requested permissions:/,/install permissions:/p'
}
exercise() {
  local name="$1" suite="${2:-ScreenMatrixTest}"
  local log="$frames/$name.txt"
  timeout 360 adb shell am instrument -w -e class "$package.$suite#$name" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$log" 2>&1 || return 1
  grep -q '^OK (1 test)' "$log"
}
if [ "$PRIOR" != 0 ]; then
  adb install "upgrade/$PRIOR.apk"
  adb install "$test_apk"
  permissions > "$frames/prior-permissions.txt"
  grep -q 'android.permission.READ_CALL_LOG' "$frames/prior-permissions.txt"
  adb shell pm grant "$package" android.permission.READ_CALL_LOG
  if [ "$PRIOR" = 218 ]; then adb shell pm grant "$package" android.permission.RECORD_AUDIO; fi
  exercise seed DialerUpdateTest || status=1
  adb install -r proof/universal.apk
  exercise verifyUpdate DialerUpdateTest || status=1
else
  adb install proof/universal.apk
  adb install "$test_apk"
fi
permissions > "$frames/permissions.txt"
adb shell dumpsys package "$package" | grep -E 'versionName|versionCode|granted=true' > "$frames/installed.txt"
adb logcat -c
for part in journey offlineBefore offlineAfter turn; do
  exercise "$part" || status=1
done
# Keep instrumentation alive until a focused dialer, saved start and matching PID are observed.
exercise interrupt &
launcher=$!
stopped=0
for _ in $(seq 1 100); do
  kill -0 "$launcher" 2>/dev/null || break
  pid=$(adb shell cat "$remote/in-dialer.txt" 2>/dev/null | tr -d '\r\n' || true)
  if [[ $pid =~ ^[0-9]+$ ]] && [ "$pid" = "$(adb shell pidof "$package" | tr -d '\r\n')" ]; then
    adb shell dumpsys window | grep 'mCurrentFocus' > "$frames/focus.txt" || break
    grep -qi dialer "$frames/focus.txt" || break
    adb shell am force-stop "$package"
    if ! adb shell pidof "$package" >/dev/null; then stopped=1; fi
    break
  fi
  sleep 1
done
wait "$launcher" || true
echo "$stopped" > "$frames/stop.txt"
test "$stopped" = 1 || status=1
exercise restore || status=1
adb pull "$remote/." "$frames/" || status=1
adb logcat -d -b crash | grep -E 'FATAL EXCEPTION|Process: com.authorityclosers.salesxray|at com.authorityclosers.salesxray|Fatal signal|Caused by: ' > "$frames/crashes.txt" || true
grep -h 'shortMsg=Process crashed' "$frames/"*.txt > "$out/process-events.txt" || true
cat "$out/process-events.txt" >> "$frames/crashes.txt"

if [ -s device/demo.apk ]; then
  adb install device/demo.apk
  adb install device/test.apk
  timeout 420 adb shell am instrument -w "$package.demo.test/$package.ScreenRunner" > "$frames/device.txt" 2>&1 || status=1
  mkdir "$frames/demo"
  adb pull "/sdcard/Android/data/$package.demo/files/real-screens/." "$frames/demo/" || status=1
  grep -q '^OK (1 test)' "$frames/device.txt" || status=1
fi
exit "$status"
