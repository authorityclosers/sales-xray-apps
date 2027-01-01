#!/usr/bin/env bash
# Synthetic provider and authenticated API responses, real Android permission, storage and reboot.
set -euo pipefail
sdk=${ANDROID_HOME:-$ANDROID_SDK_ROOT}
image='system-images;android-33;google_apis;x86_64'
set +o pipefail
yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" --install emulator platform-tools "$image" >/dev/null
set -o pipefail
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd -n company -k "$image" -d pixel_6 --force -p "$ANDROID_AVD_HOME/company.avd" >/dev/null
"$sdk/emulator/emulator" -avd company -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect -camera-back none -camera-front none >"$RUNNER_TEMP/emulator.log" 2>&1 &
export PATH="$sdk/platform-tools:$PATH"
wait_for_boot() {
  timeout 180 adb wait-for-device
  for _ in $(seq 1 100); do
    if [ "$(timeout 5 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r\n' || true)" = 1 ]; then
      adb shell input keyevent 82
      return 0
    fi
    sleep 3
  done
  return 1
}
wait_for_boot
package=com.authorityclosers.salesxray
outputs=apps/phone/android/app/build/outputs/apk
journey() {
  echo "Company calls · $1"
  timeout 180 adb shell am instrument -w -e class "$package.${2:-CompanyJourneyTest}#$1" "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$RUNNER_TEMP/result"
  grep -q '^OK (1 test)' "$RUNNER_TEMP/result"
  echo "- Passed $1" >> "$GITHUB_STEP_SUMMARY"
}
# Exercise the earlier APK with real granted access, active consent and an unsent call.
adb install "previous/$outputs/play/debug/app-play-debug.apk"
adb install "previous/$outputs/androidTest/play/debug/app-play-debug-androidTest.apk"
journey firstStart
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
journey pausedAndTwoLines
adb install -r "$outputs/play/debug/app-play-debug.apk"
adb install -r "$outputs/androidTest/play/debug/app-play-debug-androidTest.apk"
sleep 8
journey previousConsent
journey companyTelemetryAfterUpdate
adb install -r "$outputs/play/debug/app-play-debug.apk"
sleep 8
journey renewedConsent
# Upgrade the existing 1.0.x app with its own granted access, session, company and waiting row.
adb uninstall "$package"
adb install "installed/$outputs/play/debug/app-play-debug.apk"
adb shell pm grant "$package" android.permission.READ_CALL_LOG
adb shell pm grant "$package" android.permission.READ_PHONE_STATE
journey installedAccount InstalledCompanyTest
adb install -r "$outputs/play/debug/app-play-debug.apk"
sleep 8
journey installedCompanyUpdate
# Fresh install in this isolated emulator for the independent first-use journey.
adb uninstall "$package"
adb install "$outputs/play/debug/app-play-debug.apk"
journey firstStart
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
journey twoHundredLeadCallsAndOneHundredOthers
journey twoPeopleAndSignOut
journey confirmedCallsAndNewSignIn
journey localPagesAcrossHistoryChanges
journey localBookUsesThisBoot
journey localChangeAndOfflineCall
adb reboot
sleep 6
wait_for_boot
journey offlineReceiptAfterReboot
journey clockSetBackBeforeConsent
journey leadAssignmentAppliesToEveryCheck
journey dailyRepairAndRecentChecks
journey twoReadyLines
journey removedLineStillNeedsChoice
journey twoLinesWaitForChoice
journey distinctAccountsAndLineChanges
# Set the optional notification grant for the notice test after the independent reboot.
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
journey pausedAndTwoLines
# Reinstall in place with the same signature while a call is waiting.
adb install -r "$outputs/play/debug/app-play-debug.apk"
sleep 8
journey updated
adb shell pm revoke "$package" android.permission.READ_CALL_LOG
journey revoked
adb reboot
sleep 6
wait_for_boot
# The revoked state and outbox survive boot. Restore access on the running device.
journey revoked
adb shell pm grant "$package" android.permission.READ_CALL_LOG
journey restored
journey settingsOff
journey staysOff
adb install -r "$outputs/play/debug/app-play-debug.apk"
sleep 8
journey staysOff
adb reboot
sleep 6
wait_for_boot
journey staysOff
journey pageSetupAndSessionChanges
journey anotherSellerCanPause
journey settingsRetriesLocalStop
journey oneReceiptForTwoDialAttempts
