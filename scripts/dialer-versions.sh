#!/usr/bin/env bash
set -euo pipefail
source ../../scripts/dialer-boot.sh
(cd pair && sha256sum -c SHA256SUMS)
cp pair/SHA256SUMS "$frames/"
# The upstream x64 test engine uses a separate package name. Use the
# development provider ID on this disposable Android 10 image only.
test "$(adb shell getprop ro.build.type | tr -d '\r')" = userdebug
tools=$(ls -d "$ANDROID_HOME"/build-tools/*/ | sort -V | tail -1)
curl --max-time 180 --retry 2 -fsSL https://github.com/bromite/bromite/releases/download/99.0.4844.77/x64_SystemWebView.apk -o "$out/original.apk"
python3 ../../scripts/dialer-provider99.py "$out/original.apk" "$out/local.apk"
"${tools}zipalign" -f -p 4 "$out/local.apk" "$out/aligned.apk"
# Same ephemeral debug identity as the installed demo and its instrumentation.
export DEMO_TOOL="${tools}apksigner"
cat >> android/app/build.gradle <<'GRADLE'
if (demoRun) {
    tasks.register('prepareTestProvider', Exec) {
        def cfg = android.signingConfigs.debug
        environment 'DEMO_STORE', cfg.storePassword
        environment 'DEMO_KEY', cfg.keyPassword
        def tmp = System.getenv('RUNNER_TEMP')
        commandLine System.getenv('DEMO_TOOL'), 'sign', '--ks', cfg.storeFile,
            '--ks-key-alias', cfg.keyAlias, '--ks-pass', 'env:DEMO_STORE', '--key-pass', 'env:DEMO_KEY',
            '--out', tmp + '/provider.apk', tmp + '/aligned.apk'
    }
}
GRADLE
(cd android && ./gradlew -PsxDialer -PsxDemo :app:prepareTestProvider)
"${tools}apksigner" verify "$out/provider.apk"
python3 - "$out" <<'PYTHON'
from pathlib import Path
from zipfile import ZipFile
import sys
root = Path(sys.argv[1])
with ZipFile(root / "original.apk") as original, ZipFile(root / "provider.apk") as dev:
    for name in original.namelist():
        if name.startswith("META-INF/"):
            continue
        expected = original.read(name)
        if name in {"AndroidManifest.xml", "resources.arsc"}:
            expected = expected.replace("org.bromite.webview\0".encode("utf-16le"), "com.android.webview\0".encode("utf-16le"))
        assert expected == dev.read(name), name
PYTHON
adb install "$out/provider.apk"
adb shell cmd webviewupdate set-webview-implementation com.android.webview
sleep 3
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
