#!/bin/bash
# Capture both portrait sizes at native resolution on fresh devices.
set -euo pipefail
app="$RUNNER_TEMP/derived/Build/Products/Debug-iphonesimulator/App.app"
bundle=com.authorityclosers.salesxray
runtime=$(xcrun simctl list runtimes -j | node -e '
  const runtimes = JSON.parse(require("fs").readFileSync(0, "utf8")).runtimes;
  const ios = runtimes.filter(r => r.isAvailable && r.identifier.includes(".iOS-"));
  console.log(ios.sort((a,b) => b.version.localeCompare(a.version, "en", {numeric:true}))[0].identifier);')

capture() (
  size=$1 width=$2 height=$3
  shift 3
  device=""
  for model in "$@"; do
    if device=$(xcrun simctl create "Phone-$size" "com.apple.CoreSimulator.SimDeviceType.$model" "$runtime"); then
      break
    fi
    device=""
  done
  test -n "$device"
  trap 'xcrun simctl shutdown "$device" || true' EXIT
  xcrun simctl bootstatus "$device" -b
  xcrun simctl install "$device" "$app"
  xcrun simctl launch "$device" "$bundle" --check-company-phone
  # Look twice on a cold start. Keep system and page logs off the runner output.
  for delay in 25 50; do
    sleep "$delay"
    if [ "$delay" = 25 ]; then suffix=25s; else suffix=75s; fi
    shot="dist/iphone-$size-$suffix.png"
    xcrun simctl io "$device" screenshot "$shot"
    test "$(sips -g pixelWidth "$shot" | awk '/pixelWidth:/ {print $2}')" = "$width"
    test "$(sips -g pixelHeight "$shot" | awk '/pixelHeight:/ {print $2}')" = "$height"
    xcrun simctl spawn "$device" launchctl list | awk -v app="$bundle" '
      $1 ~ /^[0-9]+$/ && index($3, app) { running=1 }
      END { exit !running }'
  done
  data=$(xcrun simctl get_app_container "$device" "$bundle" data)
  test -f "$data/Library/Caches/company-phone-ok"
  echo "Verified the company user agent and phone bridge on $size"
)
capture 6.9 1320 2868 iPhone-16-Pro-Max iPhone-17-Pro-Max
capture 6.5 1284 2778 iPhone-14-Plus iPhone-13-Pro-Max iPhone-12-Pro-Max
