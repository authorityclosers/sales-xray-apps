#!/usr/bin/env bash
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
mkdir -p "$frames/system"
# Keep every buffer starting before the first install, including the earliest process starts.
system="$frames/system"
adb root > "$system/adb.txt" 2>&1 || true
adb wait-for-device
adb shell id >> "$system/adb.txt"
adb logcat -b all -v threadtime > "$system/logcat.txt" 2>&1 &
logger_pid=$!
snapshot() {
  adb shell dumpsys activity exit-info > "$system/$1-exit-info.txt" 2>&1 || true
  adb shell ls -l /data/tombstones > "$system/$1-tombstones.txt" 2>&1 || true
}
finish() {
  set +e
  snapshot final
  adb shell dumpsys dropbox --print SYSTEM_TOMBSTONE > "$system/dropbox.txt" 2>&1
  adb pull /data/tombstones "$system/tombstones" > "$system/pull.txt" 2>&1
  kill "$logger_pid"
  wait "$logger_pid"
  gzip -f "$system/logcat.txt"
}
trap finish EXIT
snapshot baseline
