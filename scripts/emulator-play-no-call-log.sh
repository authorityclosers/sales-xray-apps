#!/usr/bin/env bash
# The Play build without call history (-PsxNoCallLog) on an emulator, as a phone that updates to it:
#   1. the Play build with call history, with work-call logging and automatic uploads left on (as on 1.0.214),
#   2. updated in place to the debug build without call history: both switch off by themselves, no crash,
#   3. updated again to the universal APK made from the final release bundle: no call log or SMS permission
#      requested or granted, no permission dialog on start, no crash; screenshots of the first screen.
# Everything uses this runner's throwaway key; no sign-in, no network test account, no real calls.
#   scripts/emulator-play-no-call-log.sh RUN_NUMBER DIR   (DIR holds the artifact sales-xray-play-no-call-log-N-test)
set -euo pipefail
run=$1
dir=$2
out=${3:-no-call-log-proof}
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
"$sdk/emulator/emulator" -avd nocalllog -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect -camera-back none -camera-front none >"$out/emulator.txt" 2>&1 &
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

with="$dir/sales-xray-play-with-call-log-0.3.${run}-debug.apk"
without="$dir/sales-xray-play-no-call-log-0.3.${run}-debug.apk"
universal="$dir/sales-xray-play-no-call-log-0.3.${run}-universal.apk"

requested() { adb shell dumpsys package "$package" | sed -n '/requested permissions:/,/install permissions:/p'; }
crashed() { adb logcat -d -b crash | grep -E "Process: $package|FATAL EXCEPTION" || true; }
launch() {
  adb shell am force-stop "$package"
  adb shell monkey -p "$package" -c android.intent.category.LAUNCHER 1 >/dev/null
  sleep "${1:-25}"
}
prefs() { adb shell run-as "$package" cat "shared_prefs/$1.xml" 2>/dev/null || echo "(no $1.xml)"; }
focus() { adb shell dumpsys window | grep -E 'mCurrentFocus|mFocusedApp' | head -2; }

echo "== 1. The Play build with call history, logging and automatic uploads on" | tee "$out/steps.txt"
adb install "$with" | tee -a "$out/steps.txt"
requested | grep -q 'android.permission.READ_CALL_LOG' || { echo "The with-call-log build lacks READ_CALL_LOG"; exit 1; }
adb shell pm grant "$package" android.permission.READ_CALL_LOG
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
launch 20
adb shell am force-stop "$package"
printf '%s\n' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>" '<map><boolean name="on" value="true" /></map>' > "$out/on.xml"
adb shell run-as "$package" mkdir -p shared_prefs
for name in sx_call_log sx_auto_capture; do
  adb exec-in run-as "$package" sh -c "cat > shared_prefs/$name.xml" < "$out/on.xml"
  echo "$name before the update: $(prefs "$name")" | tee -a "$out/steps.txt"
done
grep -q 'name="on" value="true"' <(prefs sx_call_log) || { echo "Could not set call logging on"; exit 1; }

echo "== 2. Updated in place to the build without call history (debug)" | tee -a "$out/steps.txt"
adb logcat -c; adb logcat -b crash -c || true
adb install -r "$without" | tee -a "$out/steps.txt"
requested | tee "$out/requested-after-update-debug.txt"
launch 30
for name in sx_call_log sx_auto_capture; do echo "$name after the update: $(prefs "$name")" | tee -a "$out/steps.txt"; done
grep -q 'name="on" value="false"' <(prefs sx_call_log) || { echo "Call logging stayed on after the update"; exit 1; }
grep -q 'name="on" value="false"' <(prefs sx_auto_capture) || { echo "Automatic uploads stayed on after the update"; exit 1; }
adb shell dumpsys jobscheduler | grep -A3 "$package" > "$out/jobs-after-update.txt" || true
adb exec-out screencap -p > "$out/1-after-update.png"
c=$(crashed); [ -z "$c" ] || { echo "Crash after the update: $c"; adb logcat -d -b crash > "$out/crash.txt"; exit 1; }

echo "== 3. The universal APK from the final release bundle" | tee -a "$out/steps.txt"
adb logcat -c; adb logcat -b crash -c || true
adb install -r "$universal" | tee -a "$out/steps.txt"
requested | tee "$out/requested-universal.txt"
adb shell dumpsys package "$package" | grep -E 'versionCode|versionName|pkgFlags' | tee -a "$out/steps.txt"
if grep -E 'android\.permission\.(READ_CALL_LOG|WRITE_CALL_LOG|PROCESS_OUTGOING_CALLS|READ_SMS|SEND_SMS|WRITE_SMS|RECEIVE_SMS|RECEIVE_MMS|RECEIVE_WAP_PUSH|READ_CELL_BROADCASTS)' "$out/requested-universal.txt"; then
  echo "The installed app requests a call log or SMS permission"; exit 1
fi
if adb shell dumpsys package "$package" | grep -E 'android\.permission\.(READ_CALL_LOG|READ_SMS|SEND_SMS|RECEIVE_SMS).*granted=true'; then
  echo "A call log or SMS permission is still granted"; exit 1
fi
launch 30
focus | tee "$out/focus-universal.txt"
if grep -qi 'permissioncontroller\|GrantPermissionsActivity' "$out/focus-universal.txt"; then echo "A permission dialog opened on start"; exit 1; fi
adb exec-out screencap -p > "$out/2-universal-first-screen.png"
adb logcat -d | grep -E "$package|SalesX|Capacitor|chromium" | tail -300 > "$out/logcat-universal.txt" || true
c=$(crashed); [ -z "$c" ] || { echo "Crash in the universal APK: $c"; adb logcat -d -b crash > "$out/crash.txt"; exit 1; }
# Cold start again, then once more after a minute in the background (WorkManager's look would run by then).
adb shell input keyevent KEYCODE_HOME
sleep 60
launch 20
adb exec-out screencap -p > "$out/3-universal-second-start.png"
c=$(crashed); [ -z "$c" ] || { echo "Crash on the second start: $c"; adb logcat -d -b crash > "$out/crash.txt"; exit 1; }
echo "PASS: updated from the call-history build, logging and uploads off by themselves; the final bundle's app asks for no call log or SMS permission, opens with no permission dialog, no crash" | tee -a "$out/steps.txt"
