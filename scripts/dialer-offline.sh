#!/usr/bin/env bash
# Compare offline behavior on two debug builds with identical pages.
set -euo pipefail
out=evidence
package=com.authorityclosers.salesxray
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
image='system-images;android-34;google_apis;x86_64'
mkdir -p "$out"
set +o pipefail
yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" --install emulator platform-tools "$image" >/dev/null
set -o pipefail
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd -n nocalllog -k "$image" -d pixel_6 --force -p "$ANDROID_AVD_HOME/nocalllog.avd" >/dev/null
"$sdk/emulator/emulator" -avd nocalllog -no-window -no-snapshot -no-boot-anim -gpu off -feature -Vulkan -no-audio -camera-back none -camera-front none -memory 3072 >"$out/emulator.txt" 2>&1 &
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
# A 360 dp wide phone without host Vulkan rendering during repeated WebView restarts.
adb shell wm size 720x1494
adb shell wm density 320
adb shell settings put system font_scale 1.3
adb logcat -b crash -c
adb install test.apk
adb shell dumpsys webviewupdate > "$out/webview.txt"
sha256sum control.apk updated.apk test.apk > "$out/hashes.txt"
result=0
for version in updated control; do
  adb install -r "$version.apk"
  adb shell pm clear "$package"
  adb logcat -c
  adb logcat -v threadtime -s OfflineProbe:I AndroidRuntime:E chromium:W ActivityManager:I DEBUG:F TestRunner:I Capacitor:W > "$out/$version.log" &
  logger=$!
  status=0
  timeout 100 adb shell am instrument -w -e class "$package.DialerUpdateTest#offlineNavigation" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$out/$version.txt" || status=$?
  echo "$status" > "$out/$version.status"
  if [ "$status" -ne 0 ]; then
    result=1
    timeout 10 adb shell dumpsys activity top > "$out/$version-top.txt" || true
    timeout 10 adb shell dumpsys activity exit-info "$package" > "$out/$version-exit.txt" || true
  fi
  kill "$logger" 2>/dev/null || true
  adb pull "/sdcard/Android/data/$package/files/retry.png" "$out/$version.png" || true
  adb shell am force-stop "$package"
done
grep -F 'Native retry after a failed navigation' "$out/control.txt"
grep -F 'OK (1 test)' "$out/updated.txt"
exit "$result"
