#!/usr/bin/env bash
set -euo pipefail
source ../../scripts/dialer-boot.sh
mkdir -p compact
tools=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)
export DEMO_TOOL="${tools}apksigner"
test_apk=android/app/build/outputs/apk/androidTest/play/demo/app-play-demo-androidTest.apk
trace_apk=android/app/build/outputs/apk/play/demo/app-play-demo.apk
walk() {
  local name=$1 apk=$2
  local dest="compact/$name"
  mkdir -p "$dest"
  adb install "$apk"
  adb shell svc wifi disable
  adb shell svc data disable
  adb install "$test_apk"
  adb shell dumpsys package "$package.demo" > "$dest/package.txt"
  timeout 360 adb shell am instrument -w -e class "$package.ScreenMatrixTest#demoWalk" \
    "$package.demo.test/$package.ScreenRunner" > "$dest/test.txt" 2>&1
  snapshot "$name"
  adb pull "/sdcard/Android/data/$package.demo/files/real-screens/." "$dest/"
  grep -q '^OK (1 test)' "$dest/test.txt"
  test "$(wc -l < "$dest/completed.txt")" -eq 18
  grep -qx '18-signed-out' "$dest/completed.txt"
  while read -r frame; do test -s "$dest/$frame.png"; done < "$dest/completed.txt"
}
if [ ! -s compact/requested.txt ]; then
  adb logcat -v raw -s DemoFile:I > "$RUNNER_TEMP/demo-files" &
  capture=$!
  walk trace "$trace_apk"
  kill "$capture" || true
  wait "$capture" || true
  sed '/^---------/d; /^$/d' "$RUNNER_TEMP/demo-files" | sort -u > compact/requested.txt
  adb uninstall "$package.demo.test"
  adb uninstall "$package.demo"
fi
python3 ../../scripts/dialer-compact.py pack
"${tools}zipalign" -f 4 subset.apk aligned.apk
(cd android && ./gradlew -PsxDialer -PsxDemo -PsxTrace :app:packScreenDemo)
apk=compact/demo-small.apk
"$DEMO_TOOL" verify "$apk"
python3 ../../scripts/dialer-compact.py verify | tee compact/verification.txt
(cd compact && sha256sum demo-small.apk > SHA256SUMS)
walk replay "$apk"
installed=$(adb shell pm path "$package.demo" | tr -d '\r' | sed -n 's/^package://p')
adb pull "$installed" "$RUNNER_TEMP/installed.apk"
cmp "$apk" "$RUNNER_TEMP/installed.apk"
cmp compact/trace/completed.txt compact/replay/completed.txt
echo "Installed package bytes match and all 18 frames replayed" >> compact/verification.txt
test "$(wc -c < "$apk")" -lt 9000000
