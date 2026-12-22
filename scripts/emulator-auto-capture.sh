#!/usr/bin/env bash
# Synthetic audio and a mocked own API. No real calls, API traffic or prompt interaction.
set -euo pipefail
run=$1
package=com.authorityclosers.salesxray.dev
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
image='system-images;android-33;google_apis;x86_64'
set +o pipefail
yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" --install emulator platform-tools "$image" >/dev/null
set -o pipefail
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd -n capture -k "$image" -d pixel_6 --force -p "$ANDROID_AVD_HOME/capture.avd" >/dev/null
"$sdk/emulator/emulator" -avd capture -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect -camera-back none -camera-front none >auto-capture-emulator.txt 2>&1 &
export PATH="$sdk/platform-tools:$PATH"
booted=0
for _ in $(seq 1 100); do
  if [ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)" = 1 ]; then booted=1; break; fi
  sleep 5
done
[ "$booted" = 1 ] || { tail -60 auto-capture-emulator.txt; exit 1; }
adb install "dist/sales-xray-dev-android-0.3.${run}-test.apk"
adb install "dist/sales-xray-dev-android-0.3.${run}-device-tests.apk"
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
# Uploads say "ok" only on a phone that is set up: with call history and recordings allowed too. The tests after this one
# start without them, as before.
for perm in READ_CALL_LOG READ_MEDIA_AUDIO; do adb shell pm grant "$package" "android.permission.$perm"; done
adb shell am instrument -w -e class com.authorityclosers.salesxray.CaptureUploadTest "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee auto-capture-proof.txt
grep -q '^OK (31 tests)' auto-capture-proof.txt
for perm in READ_CALL_LOG READ_MEDIA_AUDIO; do adb shell pm revoke "$package" "android.permission.$perm"; done
# Fast upload (18 Nov 2026): a new audio file wakes capture by itself, timed (SXTEST triggerMs).
adb logcat -c
adb shell am instrument -w -e class com.authorityclosers.salesxray.CaptureTriggerTest "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee auto-capture-trigger.txt
adb logcat -d -s SXTEST | tee -a auto-capture-trigger.txt
grep -q '^OK (3 tests)' auto-capture-trigger.txt
# P0-4: durable scoped miss evidence, lost grants and identity-bound state reports.
adb shell am instrument -w -e class com.authorityclosers.salesxray.CaptureHealthTest "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee auto-capture-health.txt
grep -q '^OK (12 tests)' auto-capture-health.txt

# P0-1 phone failures: provider-row binding, restart replay and observed-ring preservation.
adb shell am instrument -w -e class com.authorityclosers.salesxray.TrackedCallsTest "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee auto-capture-tracked-calls.txt
grep -q '^OK (6 tests)' auto-capture-tracked-calls.txt
