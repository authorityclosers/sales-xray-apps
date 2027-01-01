#!/usr/bin/env bash
set -euo pipefail
sdk=$ANDROID_HOME
image='system-images;android-34;google_apis;x86_64'
set +o pipefail
yes | "$sdk/cmdline-tools/latest/bin/sdkmanager" --install emulator platform-tools "$image" >/dev/null
set -o pipefail
export ANDROID_AVD_HOME="$HOME/.android/avd"
mkdir -p "$ANDROID_AVD_HOME"
echo no | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd -n direct -k "$image" -d pixel_6 --force -p "$ANDROID_AVD_HOME/direct.avd" >/dev/null
"$sdk/emulator/emulator" -avd direct -no-window -no-snapshot -no-boot-anim -gpu swiftshader_indirect -camera-back none -camera-front none >"$RUNNER_TEMP/emulator.log" 2>&1 &
export PATH="$sdk/platform-tools:$PATH"
timeout 420 adb wait-for-device
timeout 300 adb shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done'
adb shell svc wifi disable
adb shell svc data disable
pkg=com.authorityclosers.salesxray
exercise() {
  adb shell am instrument -w -e enabled "$enabled" -e class "$pkg.$1" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "proof/$2.txt"
  grep -q "^OK ($3 test" "proof/$2.txt"
}
for enabled in false true; do
  adb install "$RUNNER_TEMP/base.apk"
  adb install -r "$RUNNER_TEMP/tests.apk"
  if [ "$enabled" = false ]; then
    adb shell am instrument -w -e class "$pkg.DirectScanTest#offWithinRow" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" > "$RUNNER_TEMP/scan.txt"
    grep -q 'batches at switch' "$RUNNER_TEMP/scan.txt" || { cat "$RUNNER_TEMP/scan.txt"; exit 1; }
    echo 'Scan fixture distinguishes the two versions' | tee -a proof/checks.txt
  fi
  exercise 'DirectUpdateTest#seed' "seed-$enabled" 1
  adb install -r "$RUNNER_TEMP/update.apk"
  exercise 'DirectUpdateTest#verify' "verify-$enabled" 1
  if [ "$enabled" = false ]; then
    adb uninstall "$pkg"
  fi
done
exercise DirectScanTest scan 7
adb install direct-dev.apk
adb shell pm path "$pkg.dev"
adb shell pm path "$pkg"
adb install direct-dev-tests.apk
adb shell am instrument -w -e class "$pkg.DirectScanTest" "$pkg.dev.test/androidx.test.runner.AndroidJUnitRunner" | tee proof/phone-check.txt
grep -q '^OK (7 tests)' proof/phone-check.txt
