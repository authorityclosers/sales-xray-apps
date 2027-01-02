#!/usr/bin/env bash
# Same package, same runner signature, two earlier versions and the candidate release APK.
set -euo pipefail
dir=$1
out=$2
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

adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable
# A 360 dp wide phone without host Vulkan rendering during repeated WebView restarts.
adb shell wm size 720x1494
adb shell wm density 320
adb shell settings put system font_scale 1.3
adb logcat -b crash -c
requested() { adb shell dumpsys package "$package" | sed -n '/requested permissions:/,/install permissions:/p'; }
exercise() {
  local suite=${2:-DialerUpdateTest}
  # A signed-out response correctly clears the last workspace. These fixtures
  # require a disconnected phone until they supply their own company replies.
  adb shell dumpsys connectivity | grep 'Active default network' > "$out/$version-$1-network.txt"
  grep -q 'Active default network: none' "$out/$version-$1-network.txt"
  if ! adb shell am instrument -w -e fixture "$version" -e class "$package.$suite#$1" "$package.test/androidx.test.runner.AndroidJUnitRunner" |
      tee "$out/$version-$1.txt" || ! grep -q '^OK (1 test)' "$out/$version-$1.txt"; then
    adb get-state || true
    timeout 8 adb exec-out screencap -p > "$out/$version-$1.png" || true
    timeout 8 adb logcat -d -b crash | grep -E 'FATAL EXCEPTION|Process: com.authorityclosers.salesxray|at com.authorityclosers.salesxray' | tail -30 || true
    exit 1
  fi
}
upgrade() {
  adb install "$dir/${version%%-*}.apk"
  adb install -r "$dir/instrumentation.apk"
  requested > "$out/before-$version.txt"
  grep -q 'android.permission.READ_CALL_LOG' "$out/before-$version.txt"
  adb shell pm grant "$package" android.permission.READ_CALL_LOG
  if [ "$version" = 218 ]; then adb shell pm grant "$package" android.permission.RECORD_AUDIO; fi
  adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
  exercise seed
  exercise verifySeed
  adb install -r "$dir"/sales-xray-android-play-*-test.apk
  requested > "$out/after-$version.txt"
  if grep -Eq 'android.permission.(READ_CALL_LOG|WRITE_CALL_LOG|PROCESS_OUTGOING_CALLS|READ_PHONE_STATE|READ_MEDIA_AUDIO|RECORD_AUDIO|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE|READ_SMS|WRITE_SMS|SEND_SMS|RECEIVE_SMS|RECEIVE_MMS|RECEIVE_WAP_PUSH|READ_CELL_BROADCASTS)' "$out/after-$version.txt"; then
    echo "Unexpected permissions after update"; exit 1
  fi
  for permission in READ_CALL_LOG RECORD_AUDIO; do
    if adb shell dumpsys package "$package" | grep "android.permission.$permission: granted=true"; then exit 1; fi
  done
  # Try the old scheduled job before starting our Activity. Its service must
  # be absent even when Android kept a scheduler entry across replacement.
  adb shell cmd jobscheduler run -f "$package" 716 > "$out/job-$version.txt" 2>&1 || true
  if adb logcat -d -b crash | grep -F "Process: $package"; then exit 1; fi
  exercise verifyUpdate
  adb pull "/sdcard/Android/data/$package/files/choice.png" "$out/choice-$version.png"
  test -s "$out/choice-$version.png"
  adb shell am force-stop "$package"
  exercise verifyRetired
  if [ "$version" != 218 ]; then adb uninstall "$package"; fi
}
for version in 154 154-queued 218; do upgrade; done
adb shell pm clear "$package"
version=journey
exercise emptyUpdate
adb pull "/sdcard/Android/data/$package/files/empty.txt" "$out/empty.txt"
adb shell pm clear "$package"
exercise failedNativeSave NativeSaveTest
exercise failedDialSave NativeSaveTest
exercise failedStart NativeSaveTest
adb shell pm clear "$package"
exercise restartAndOwners LocalChoiceTest
adb shell pm clear "$package"
exercise choices
adb shell pm clear "$package"
for attempt in 1 2 3 4; do
  version="journey-$attempt"
  exercise failedCleanup
done
version=journey
adb shell pm clear "$package"
exercise withinDeadline
adb shell pm clear "$package"
exercise stalledCleanup
adb shell pm clear "$package"
exercise lateCleanup
adb shell pm clear "$package"
exercise incompatibleMirror
adb shell pm clear "$package"
exercise routes
adb shell pm clear "$package"
exercise sellerSessions
adb shell pm clear "$package"
# Stop the process as soon as the signed-out page shows, and once ten seconds later.
for seconds in 0 10; do
  version=signout-$seconds
  adb shell am instrument -w -e fixture "$version" -e class "$package.DialerUpdateTest#offlineSignOut" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$out/$version.txt" 2>&1 &
  run=$!
  timeout 180 adb logcat -m 1 -e "$version" -s DialerSignOut:I || { cat "$out/$version.txt"; exit 1; }
  sleep "$seconds"
  adb shell am force-stop "$package"
  wait "$run" || true
  exercise signedOutStart
  adb shell pm clear "$package"
done
exercise accountClosure
adb shell pm clear "$package"
exercise nativeActions
exercise offlineNavigation
adb shell pm clear "$package"
exercise rendererLoss
adb shell pm clear "$package"
exercise backFromManualEntry
adb shell pm clear "$package"
exercise answer
exercise leaveInDialer
adb shell am force-stop "$package"
exercise differentSeller
adb shell am force-stop "$package"
adb logcat -c
adb logcat -v brief -s DialerJourney:I > "$out/restart-stages.txt" &
trace=$!
(
  sleep 14
  timeout 5 adb exec-out screencap -p > "$out/restart.png" || true
) &
shot=$!
exercise cancelAfterRestart
kill "$trace" "$shot" 2>/dev/null || true
for theme in no yes; do
  adb shell input keyevent KEYCODE_HOME
  adb shell am force-stop "$package"
  adb shell cmd uimode night "$theme"
  sleep 3
  version=offline-$theme
  exercise offlineStart
  adb pull "/sdcard/Android/data/$package/files/focus.txt" "$out/focus-$theme.txt"
  grep -q "$package" "$out/focus-$theme.txt"
  adb pull "/sdcard/Android/data/$package/files/offline.png" "$out/first-screen-$theme.png"
  test -s "$out/first-screen-$theme.png"
done
if adb logcat -d -b crash | grep -F "Process: $package"; then exit 1; fi
# Also repeat the earlier-origin update on twenty independent installations.
adb uninstall "$package"
for version in 154-{01..20}; do upgrade; done
echo "PASS: 154 and 218 updates, session, company, scoped lead, dialer, outcome, follow-up, cancellation and restart"
