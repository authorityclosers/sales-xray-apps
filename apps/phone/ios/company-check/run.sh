#!/bin/bash
# Build disposable simulator copies. Only the loopback origin differs from
# production. The release archive and live-site smoke check have separate jobs.
set -euo pipefail
phone="$PWD"
work="$RUNNER_TEMP/company"
mkdir -p "$work" "$phone/real-screens"
bundle=com.authorityclosers.salesxray
xcrun simctl list devices available -j | node ios/company-check/devices.mjs > "$work/matrix"
cat "$work/matrix"
test -s "$work/matrix"
build() (
  number=$1 ref=$2
  dest="$work/$number"
  mkdir -p "$dest"
  git -C "$GITHUB_WORKSPACE" archive "$ref" apps/phone | tar -x -C "$dest"
  cd "$dest/apps/phone"
  python3 - <<'PY'
from pathlib import Path
import json
import plistlib

url = "http://localhost:8765"
config = Path("capacitor.config.json")
data = json.loads(config.read_text())
# Keep the normal start path. Capacitor also checks that path in the bundle.
data["server"].update(url=url, cleartext=True)
plist = Path("ios/App/App/Info.plist")
info = plistlib.loads(plist.read_bytes())
info.setdefault("NSAppTransportSecurity", {})["NSAllowsLocalNetworking"] = True
plist.write_bytes(plistlib.dumps(info))
config.write_text(json.dumps(data))
for name in ["SignInRules", "CompanyPhone", "CallReturn"]:
    path = Path("ios/App/App") / (name + ".swift")
    if not path.exists():
        continue
    text = path.read_text().replace("https://app.salesxray.in", url).replace('"app.salesxray.in"', '"localhost"')
    text = text.replace('== "https"', '== "http"').replace('url.port == nil', 'url.port == 8765')
    text = text.replace('port == 443', 'port == 8765')
    path.write_text(text)
# Signal only after UIKit presents the real fallback, without tapping or
# manufacturing the alert. This runs in the disposable simulator copy.
tools = Path("ios/App/App/PhoneTools.swift")
if tools.exists():
    before = "web?.window?.rootViewController?.present(alert, animated: true)"
    text = tools.read_text()
    assert text.count(before) == 1
    tools.write_text(text.replace(before, before + """ { [weak self] in
            self?.web?.evaluateJavaScript("window.phoneUnavailable = true", completionHandler: nil)
        }"""))
PY
  npm ci --ignore-scripts --no-audit --no-fund
  npx cap sync ios
  xcodebuild -quiet -project ios/App/App.xcodeproj -scheme App -configuration Debug \
    -sdk iphonesimulator -destination 'generic/platform=iOS Simulator' \
    -derivedDataPath "$dest/build" MARKETING_VERSION="1.0.$number" CURRENT_PROJECT_VERSION="$number" \
    CODE_SIGNING_ALLOWED=NO build
)

run() {
  number=$1 mode=$2
  rm -f "$work/done" "$work/failed"
  echo "$mode" > "$work/mode"
  xcrun simctl install "$device" "$work/$number/build/Build/Products/Debug-iphonesimulator/App.app"
  xcrun simctl launch "$device" "$bundle" -AppleLanguages '(en)' -AppleLocale en_IN
  for i in {1..180}; do
    if test -f "$work/failed"; then echo "Failed at $mode"; return 1; fi
    if test -f "$work/done"; then
      sleep 2
      xcrun simctl terminate "$device" "$bundle"
      echo "Completed $mode for 1.0.$number"
      return
    fi
    sleep 1
  done
  xcrun simctl io "$device" screenshot "$output/timeout-$mode.png"
  return 1
}

build "$GITHUB_RUN_NUMBER" HEAD
for pair in 17:a2a5c8eefbd287d17fe43231de8615f6e3d49dc2 22:79209d8ed05a4a4203d81d72cfce4ce5781f2ee6; do
  build "${pair%:*}" "${pair#*:}"
done

journey() (
  device=$1
  theme=$2
  size=$3
  output="$phone/real-screens/$size-$theme"
  mkdir -p "$output"
  rm -f "$work/second" "$work/dark"
  xcrun simctl bootstatus "$device" -b
  xcrun simctl ui "$device" appearance "$theme"
  if test "$theme" = dark; then
    touch "$work/dark"
    xcrun simctl ui "$device" content_size accessibility-large
  else
    xcrun simctl ui "$device" content_size large
  fi
  xcrun simctl status_bar "$device" override --time 10:00 --batteryState charged --batteryLevel 100
  serve() {
    python3 ios/company-check/serve.py "$GITHUB_WORKSPACE/platform/apps/sales-xray-web/out" "$work" "$output" "$device" &
    server=$!
    sleep 1
    kill -0 "$server"
  }
  serve
  trap 'kill "$server" 2>/dev/null || true; xcrun simctl shutdown "$device" || true' EXIT
  run "$GITHUB_RUN_NUMBER" pictures
  # Kill the fixture service and relaunch the same app without a server.
  kill "$server"
  wait "$server" || true
  xcrun simctl launch "$device" "$bundle"
  sleep 6
  xcrun simctl io "$device" screenshot "$output/13-offline.png"
  xcrun simctl terminate "$device" "$bundle"
  rm -f "$work/second"
  serve
  run "$GITHUB_RUN_NUMBER" restart
  for old in 17 22; do
    rm -f "$work/second"
    xcrun simctl uninstall "$device" "$bundle"
    run "$old" seed
    run "$GITHUB_RUN_NUMBER" upgrade
    mv "$output/15-updated.png" "$output/15-updated-$old.png"
    echo "Verified session cookie, workspace and signed-in Calls after 1.0.$old"
  done
  xcrun simctl uninstall "$device" "$bundle"
  python3 - "$output" <<'PYTHON'
from PIL import Image
from pathlib import Path
import sys
images = sorted(Path(sys.argv[1]).glob("*.png"))
assert len(images) == 17
for path in images:
    assert path.stat().st_size > 30720, path.name
    with Image.open(path) as im:
        assert im.height > im.width and im.convert("RGB").getcolors(64) is None, path.name
PYTHON
)

while read -r device size <&3; do
  for theme in light dark; do
    echo "$size $theme"
    journey "$device" "$theme" "$size"
  done
done 3< "$work/matrix"
