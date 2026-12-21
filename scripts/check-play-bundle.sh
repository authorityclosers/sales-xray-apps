#!/usr/bin/env bash
# What a Google Play bundle really asks for, read from the FINAL .aab (not the source manifests), and the proof
# kept beside it (Plan B, 21 Dec 2026: Google refused the READ_CALL_LOG declaration, and any active bundle that
# declares it blocks publishing on every track).
#
#   scripts/check-play-bundle.sh BUNDLE.aab OUT_DIR [--no-call-log]
#
# Env: BUNDLETOOL (bundletool-all jar), AAPT2 (optional; else the newest in $ANDROID_HOME/build-tools).
# Writes OUT_DIR/permissions.txt (bundletool's manifest, then aapt2's permissions of a universal APK built from
# the bundle), OUT_DIR/bundle-manifest.xml and OUT_DIR/universal.apk (signed with this machine's debug key if it
# has one: for a test install only). Fails when the bundle or the APK declares anything Play allows only for
# other kinds of app; with --no-call-log also anything from Play's call log and SMS groups, and any way to the
# direct-install capture app (its package, its download), which a Play build must never offer.
set -euo pipefail

aab=${1:?bundle}
out=${2:?output directory}
mode=${3:-}
: "${BUNDLETOOL:?BUNDLETOOL must name the bundletool-all jar}"
if [ -z "${AAPT2:-}" ]; then
  AAPT2="$(ls -d "${ANDROID_HOME:?}"/build-tools/*/ | sort -V | tail -1)aapt2"
fi
test -f "$aab"
mkdir -p "$out"

java -jar "$BUNDLETOOL" dump manifest --bundle="$aab" > "$out/bundle-manifest.xml"
# Signed with this machine's Android debug key when it has one (its password is Android's public default, not a
# secret), so the APK installs for a test and updates the debug builds made with the same key. Without one the
# APK is unsigned and serves only for reading its permissions.
sign=()
debug_ks=""
for candidate in "${ANDROID_USER_HOME:-}/debug.keystore" "${ANDROID_SDK_HOME:-}/.android/debug.keystore" "$HOME/.android/debug.keystore" "$HOME/.config/.android/debug.keystore"; do
  if [ -f "$candidate" ]; then debug_ks=$candidate; break; fi
done
[ -n "$debug_ks" ] || debug_ks=$(find "$HOME" -maxdepth 4 -name debug.keystore -type f 2>/dev/null | head -1)
if [ -n "$debug_ks" ]; then
  echo "Universal APK signed with the debug key at $debug_ks"
  sign=(--ks="$debug_ks" --ks-pass=pass:android --ks-key-alias=androiddebugkey --key-pass=pass:android)
fi
java -jar "$BUNDLETOOL" build-apks --bundle="$aab" --output="$out/universal.apks" --mode=universal --overwrite ${sign[@]+"${sign[@]}"}
unzip -o -q "$out/universal.apks" universal.apk -d "$out"
"$AAPT2" dump permissions "$out/universal.apk" > "$out/apk-permissions.txt"
"$AAPT2" dump badging "$out/universal.apk" | head -1 > "$out/apk-badging.txt"

# Only declarations count: <uses-permission android:name="..."> in bundletool's dump, and aapt2's
# "uses-permission: name='...'" lines.
declared() {
  {
    grep -oE '<uses-permission(-sdk-23)? [^>]*android:name="[^"]+"' "$out/bundle-manifest.xml" | sed -E 's/.*android:name="([^"]+)"/\1/'
    grep -oE "uses-permission(-sdk-23)?: name='[^']+'" "$out/apk-permissions.txt" | sed -E "s/.*name='([^']+)'/\1/"
  } | sort -u
}

# Never in a Play build (apps/phone/PLAY-STORE.md): direct calling, all-files access, the battery request, any
# foreground service (no declaration), the advertising ID and Privacy Sandbox ad permissions.
banned='^(android\.permission\.(CALL_PHONE|MANAGE_EXTERNAL_STORAGE|REQUEST_IGNORE_BATTERY_OPTIMIZATIONS|FOREGROUND_SERVICE(_[A-Z_]+)?|ACCESS_ADSERVICES_[A-Z_]+)|com\.google\.android\.gms\.permission\.AD_ID)$'
# Play's call log and SMS permission groups (Play Console help 10208820).
call_log_sms='^android\.permission\.(READ_CALL_LOG|WRITE_CALL_LOG|PROCESS_OUTGOING_CALLS|READ_SMS|SEND_SMS|WRITE_SMS|RECEIVE_SMS|RECEIVE_MMS|RECEIVE_WAP_PUSH|READ_CELL_BROADCASTS)$'
# The direct-install capture app for Dipak's team (its own package, never on Play): no package name, no
# download (its APK or release name), no intent to it anywhere in a Play build: code, resources or the web copy
# inside. Not the web app's own "sales-xray-capture-setup/1" schema, which is about call capture settings.
capture_app='in\.salesxray\.capture|com\.authorityclosers\.salesxray\.capture|sales-?xray-capture(\.apk|-latest|-android|-[0-9])|SalesXRayCapture'

failed=0
found=$(declared | grep -E "$banned" || true)
if [ -n "$found" ]; then echo "::error::The Play bundle declares: $found"; failed=1; fi
if [ "$mode" = "--no-call-log" ]; then
  found=$(declared | grep -E "$call_log_sms" || true)
  if [ -n "$found" ]; then echo "::error::The Play bundle without call history declares: $found"; failed=1; fi
  # Every entry, decompressed: dex strings, compiled resources and the bundled web app are all plain text inside.
  for archive in "$aab" "$out/universal.apk"; do
    hits=$(unzip -p "$archive" | LC_ALL=C grep -a -o -E "$capture_app" | sort | uniq -c || true)
    if [ -n "$hits" ]; then echo "::error::$(basename "$archive") names the direct-install capture app: $hits"; failed=1; fi
  done
fi

{
  echo "# Permissions of the final Play bundle"
  echo "bundle: $(basename "$aab")"
  echo "bundle sha256: $( (sha256sum "$aab" 2>/dev/null || shasum -a 256 "$aab") | cut -d' ' -f1)"
  echo "bundle bytes: $(wc -c < "$aab" | tr -d ' ')"
  echo "universal APK: $(cat "$out/apk-badging.txt")"
  echo "mode: ${mode:-play}"
  echo "checked: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo
  echo "## Declared permissions (bundletool manifest and aapt2, together)"
  declared
  echo
  echo "## Play's call log and SMS groups in it"
  declared | grep -E "$call_log_sms" || echo "none"
  echo
  echo "## Never-in-Play permissions in it"
  declared | grep -E "$banned" || echo "none"
  if [ "$mode" = "--no-call-log" ]; then
    echo
    echo "## References to the direct-install capture app (package, download) in the bundle and the APK"
    for archive in "$aab" "$out/universal.apk"; do
      n=$(unzip -p "$archive" | LC_ALL=C grep -a -c -E "$capture_app" || true)
      echo "$(basename "$archive"): ${n:-0}"
    done
  fi
  echo
  echo "## bundletool dump manifest --bundle=$(basename "$aab")"
  cat "$out/bundle-manifest.xml"
  echo
  echo "## aapt2 dump permissions universal.apk (bundletool build-apks --mode=universal)"
  cat "$out/apk-permissions.txt"
  echo
  echo "## verdict"
  if [ "$failed" = 0 ]; then echo "PASS"; else echo "FAIL"; fi
} > "$out/permissions.txt"

rm -f "$out/universal.apks"
if [ "$failed" != 0 ]; then exit 1; fi
echo "Play bundle checked: $(declared | wc -l | tr -d ' ') permissions, none banned${mode:+ ($mode)}; proof in $out/permissions.txt"
