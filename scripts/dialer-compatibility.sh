#!/usr/bin/env bash
set -euo pipefail
source ../../scripts/dialer-boot.sh
(cd pair && sha256sum -c SHA256SUMS)
cp pair/SHA256SUMS "$frames/"
adb shell cmd uimode night "$NIGHT"
sleep 3
adb install pair/app.apk
adb install pair/test.apk
remote="/sdcard/Android/data/$package/files/real-screens"
status=0
exercise() {
  local label=$1 test=$2
  mkdir "$frames/$label"
  adb shell rm -rf "$remote"
  adb shell dumpsys webviewupdate > "$frames/$label/provider.txt"
  timeout 110 adb shell am instrument -w -e class "$package.$test" \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$frames/$label/result.txt" 2>&1 || status=1
  snapshot "$label"
  adb pull "$remote/." "$frames/$label/" || status=1
  grep -q '^OK (1 test)' "$frames/$label/result.txt" || status=1
}
provider() {
  local revision=$1 hash=$2 apk="$out/webview.apk"
  local url="https://android.googlesource.com/platform/external/chromium-webview"
  if ! curl --max-time 150 --retry 1 -fsSL "$url/+/$revision/prebuilt/x86_64/webview.apk?format=TEXT" | base64 --decode > "$apk"; then
    git init -q "$out/$revision"
    git -C "$out/$revision" remote add origin "$url"
    git -C "$out/$revision" fetch --depth=1 --filter=blob:none origin "$revision"
    git -C "$out/$revision" show FETCH_HEAD:prebuilt/x86_64/webview.apk > "$apk"
  fi
  test "$(git hash-object "$apk")" = "$hash"
  adb install -r "$apk"
  adb shell cmd webviewupdate set-webview-implementation com.android.webview
  sleep 3
}
if [[ "$SCENARIO" == turns ]]; then
  for i in $(seq $((BATCH * 10 - 9)) $((BATCH * 10))); do
    exercise "$i" RotationTest#turn
    for step in 31-portrait 32-landscape 33-upright 34-sheet 35-back-sheet; do
      test -s "$frames/$i/$step.png" || status=1
    done
  done
else
  exercise original ProviderTest#updatePage
  grep -E 'Current WebView package .* 74\.' "$frames/original/provider.txt" || status=1
  provider 49831af8994acb9ed1dc214076a477fed8cfcb97 22d287df9086d8d8284f3698c3e9cec17b832e15
  exercise below ProviderTest#updatePage
  grep -E 'Current WebView package .* 96\.' "$frames/below/provider.txt" || status=1
  provider 20d965d43b2be06ca8df5889d83361145ad927c7 b07ba357223b3a3b6dc3f9ec1ae34853475ff218
  exercise shell ProviderTest#updatePage
  grep -E 'Current WebView package .* 97\.' "$frames/shell/provider.txt" || status=1
  # The AndroidX document-start interface also requires the versioned provider feature.
  provider 4a1b767e6ed756456c6d7ffbd6c2395f101e601e 2bec0e7214c4aefa3c4d6318382180b7736804c5
  exercise beforeBridge ProviderTest#updatePage
  grep -E 'Current WebView package .* 100\.' "$frames/beforeBridge/provider.txt" || status=1
  provider d87ab7af6a94f073acfea01933c03683db20da69 bff9b24b50c2aeec7f975025777048021f6b3911
  exercise minimum ScreenMatrixTest#firstFrame
  grep -E 'Current WebView package .* 101\.' "$frames/minimum/provider.txt" || status=1
  exercise lead RotationTest#turn
fi
if adb logcat -b crash -d | grep -F 'osers.salesxray'; then status=1; fi
exit "$status"
