#!/usr/bin/env bash
# Compare offline behavior on two debug builds with identical pages.
set -euo pipefail
source "$(dirname "$0")/dialer-offline-device.sh"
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
