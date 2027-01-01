#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/dialer-offline-device.sh"
sha256sum updated.apk test.apk > "$out/hashes.txt"
adb install updated.apk
result=0
for method in offlineNavigation offlineHttpNavigation; do
  adb shell pm clear "$package"
  if [ "$method" = offlineHttpNavigation ]; then adb shell cmd uimode night yes; fi
  adb logcat -c
  adb logcat -v threadtime -s OfflineProbe:I AndroidRuntime:E chromium:W ActivityManager:I DEBUG:F TestRunner:I Capacitor:W > "$out/$method.log" &
  logger=$!
  status=0
  timeout 100 adb shell am instrument -w -e class "$package.DialerUpdateTest#$method" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$out/$method.txt" || status=$?
  echo "$status" > "$out/$method.status"
  kill "$logger" 2>/dev/null || true
  if [ "$status" -ne 0 ] || ! grep -Fx 'OK (1 test)' "$out/$method.txt"; then result=1; fi
  adb pull "/sdcard/Android/data/$package/files/retry.png" "$out/$method.png" || result=1
  adb shell am force-stop "$package"
done
exit "$result"
