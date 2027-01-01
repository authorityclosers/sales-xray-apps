#!/usr/bin/env bash
set -euo pipefail
source ../../scripts/dialer-boot.sh
(cd pair && sha256sum -c SHA256SUMS)
cp pair/SHA256SUMS "$frames/"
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
case "$VERSION" in
  83) provider 8631119c7bb3b6d938c68c27faeca43f108ada90 b63e6bcb7c66025dc067ab8d1e75d09a4407d2d4 ;;
  96) provider 49831af8994acb9ed1dc214076a477fed8cfcb97 22d287df9086d8d8284f3698c3e9cec17b832e15 ;;
  97) provider 20d965d43b2be06ca8df5889d83361145ad927c7 b07ba357223b3a3b6dc3f9ec1ae34853475ff218 ;;
  101) provider d87ab7af6a94f073acfea01933c03683db20da69 bff9b24b50c2aeec7f975025777048021f6b3911 ;;
  *) exit 1 ;;
esac
adb install pair/app.apk
adb install pair/test.apk
id="$package.demo"
remote="/sdcard/Android/data/$id/files/real-screens"
adb shell dumpsys webviewupdate > "$frames/provider.txt"
grep -E "Current WebView package .* $VERSION\." "$frames/provider.txt"
adb shell dumpsys connectivity > "$frames/connectivity.txt"
status=0
exercise() {
  local label=$1 method=$2 dest="$frames/$1"
  mkdir "$dest"
  adb shell am force-stop "$id"
  adb shell pm clear "$id" | grep Success
  adb shell rm -rf "$remote"
  adb shell dumpsys webviewupdate > "$dest/provider.txt"
  grep -E "Current WebView package .* $VERSION\." "$dest/provider.txt"
  timeout 330 adb shell am instrument -w -e class "$package.$method" "$id.test/$package.ScreenRunner" > "$dest/test.txt" 2>&1 || status=1
  adb pull "$remote/." "$dest/" || status=1
  grep -q '^OK (1 test)' "$dest/test.txt" || status=1
  adb logcat -b crash -d > "$dest/crash.txt"
  if grep -Eq 'Fatal signal|FATAL EXCEPTION|osers.salesxray' "$dest/crash.txt"; then status=1; fi
}
if ((VERSION < 97)); then
  exercise update ProviderTest#updatePage
  test -s "$frames/update/update.png" || status=1
else
  exercise journey ScreenMatrixTest#demoWalk
  grep -qx '18-signed-out' "$frames/journey/completed.txt" || status=1
  test "$(wc -l < "$frames/journey/completed.txt")" -eq 21 || status=1
  if ((VERSION < 101)); then
    for trial in {1..10}; do
      exercise "$trial" ScreenMatrixTest#coldStart
      test -s "$frames/$trial/01-sign-in.png" || status=1
      grep -q 'documentStart=false status=ok' "$frames/$trial/channel.txt" || status=1
    done
  fi
fi
exit "$status"
