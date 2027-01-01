#!/bin/bash
# Capture the phone portrait sizes at native resolution on fresh devices.
set -euo pipefail
app="$RUNNER_TEMP/derived/Build/Products/Debug-iphonesimulator/App.app"
bundle=com.authorityclosers.salesxray
node --test ios/simulator-runtimes.test.mjs
runtimes=$(xcrun simctl list devices available -j | node --input-type=module -e '
  import { readFileSync } from "node:fs";
  import { portraitRuntimes } from "./ios/simulator-runtimes.mjs";
  const ids = portraitRuntimes(JSON.parse(readFileSync(0, "utf8")).devices);
  if (!ids.length) throw Error("No compatible iOS runtime");
  console.log(ids.join("\n"));')

capture() (
  size=$1 width=$2 height=$3
  shift 3
  device=""
  for runtime in $runtimes; do
    for model in "$@"; do
      if device=$(xcrun simctl create "Phone-$size" "com.apple.CoreSimulator.SimDeviceType.$model" "$runtime"); then
        echo "$size on $model ($runtime)"
        break 2
      fi
      device=""
    done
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
  for check in protected committed finished rules-failed route-blocked load-failed ok; do
    if test -f "$data/Library/Caches/company-phone-$check"; then echo "WebKit $check"; fi
  done
  test -f "$data/Library/Caches/company-phone-ok"
  echo "Verified the company user agent and phone bridge on $size"
)
capture 6.9 1320 2868 iPhone-16-Pro-Max iPhone-17-Pro-Max iPhone-18-Pro-Max
capture medium 1206 2622 iPhone-16-Pro iPhone-17-Pro iPhone-18-Pro
capture 6.5 1284 2778 iPhone-14-Plus iPhone-13-Pro-Max iPhone-12-Pro-Max
