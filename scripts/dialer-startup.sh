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
export PATH="$sdk/platform-tools:$PATH"
(cd pair && sha256sum -c SHA256SUMS)
mkdir observations
status=0
remote="/sdcard/Android/data/$package/files/real-screens"
for trial in $(seq $((BATCH * 10 - 9)) $((BATCH * 10))); do
out=observations/$trial
mkdir "$out"
echo "Not done: no instrumented start" > "$out/result.txt"
cp pair/SHA256SUMS "$out/"
"$sdk/emulator/emulator" -avd pictures -wipe-data -timezone Asia/Kolkata -no-window -no-snapshot -no-boot-anim -gpu off -feature -Vulkan -no-audio -camera-back none -camera-front none -memory 3072 >"$out/emulator.txt" 2>&1 &
emulator=$!
booted=0
for _ in $(seq 1 100); do
  if [ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)" = 1 ]; then booted=1; break; fi
  if ! kill -0 "$emulator" 2>/dev/null; then break; fi
  sleep 5
done
if [ "$booted" != 1 ]; then
  echo "Trial $trial not done: boot failed"
  status=1
  kill "$emulator" 2>/dev/null || true
  timeout 12 tail --pid="$emulator" -f /dev/null || kill -KILL "$emulator" 2>/dev/null || true
  wait "$emulator" || true
  continue
fi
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
adb logcat -b all -v threadtime > "$out/logcat.txt" 2>&1 &
logger=$!
adb shell wm size > "$out/display.txt"
adb shell wm density >> "$out/display.txt"
adb shell settings get system font_scale >> "$out/display.txt"
adb shell cmd uimode night >> "$out/display.txt"
adb shell dumpsys webviewupdate > "$out/webview.txt"
adb shell dumpsys connectivity | grep 'Active default network' > "$out/network.txt" || true
# A transport failure before installation must not discard later observations.
install_fresh() {
  local apk=$1 id=$2
  if timeout 60 adb install "$apk" > "$out/$id-install.txt" 2>&1; then return 0; fi
  timeout 20 adb wait-for-device || return 1
  timeout 10 adb shell pm path "$id" > "$out/$id-path.txt" || true
  if grep -q '^package:' "$out/$id-path.txt"; then return 1; fi
  timeout 60 adb install "$apk" > "$out/$id-retry.txt" 2>&1
}
if install_fresh pair/app.apk "$package" &&
   install_fresh pair/test.apk "$package.test"; then
adb shell dumpsys package "$package" | sed -n '/requested permissions:/,/install permissions:/p' > "$out/permissions.txt"
adb shell dumpsys package "$package" > "$out/installed.txt"
timeout 240 adb shell am instrument -w -e class "$package.ScreenMatrixTest#firstFrame" \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$out/result.txt" 2>&1 || true
else
  echo "Install did not complete" > "$out/result.txt"
fi
sleep 3
timeout 10 adb shell dumpsys activity exit-info "$package" > "$out/exits.txt" || true
timeout 10 adb shell dumpsys activity processes > "$out/processes.txt" || true
timeout 10 adb shell dumpsys window > "$out/window.txt" || true
timeout 10 adb shell dumpsys dropbox --print SYSTEM_TOMBSTONE > "$out/dropbox.txt" || true
timeout 10 adb logcat -d -b crash > "$out/crash.txt" || true
timeout 10 adb pull "$remote/." "$out" >/dev/null 2>&1 || true
kill "$logger" 2>/dev/null || true
wait "$logger" || true
if grep -q '^OK (1 test)' "$out/result.txt" && test -s "$out/01-sign-in.png" &&
   grep -q 'FirstFrame: launch ' "$out/logcat.txt" && grep -q 'FirstFrame: captured' "$out/logcat.txt" &&
   test -s "$out/exits.txt" && ! grep -Eq 'reason=5 |CRASH\(NATIVE\)' "$out/exits.txt"; then
    echo "Trial $trial passed"
else
    echo "Trial $trial stopped"
    status=1
    timeout 8 adb root > "$out/root.txt" 2>&1 || true
    timeout 10 adb wait-for-device || true
    timeout 15 adb pull /data/tombstones "$out/" >> "$out/root.txt" 2>&1 || true
fi
gzip "$out/logcat.txt"
timeout 10 adb emu kill >/dev/null || true
timeout 12 tail --pid="$emulator" -f /dev/null || kill -KILL "$emulator" 2>/dev/null || true
wait "$emulator" || true
done
exit "$status"
