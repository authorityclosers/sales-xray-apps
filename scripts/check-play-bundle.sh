#!/usr/bin/env bash
# Read permissions from the release bundle and independently from its installable APK.
#   scripts/check-play-bundle.sh BUNDLE.aab OUT_DIR [--no-call-log [--signed]]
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
case "$mode:${4:-}" in
  :|--no-call-log:|--no-call-log:--signed) ;;
  *) echo "Unknown bundle check mode"; exit 2 ;;
esac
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
"$AAPT2" dump badging "$out/universal.apk" | sed -n '1p' > "$out/apk-badging.txt"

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
call_log_sms='^android\.permission\.(READ_CALL_LOG|WRITE_CALL_LOG|PROCESS_OUTGOING_CALLS|READ_SMS|SEND_SMS|WRITE_SMS|RECEIVE_SMS|RECEIVE_MMS|RECEIVE_WAP_PUSH|READ_CELL_BROADCASTS|RECORD_AUDIO|READ_PHONE_STATE|READ_PHONE_NUMBERS|MODIFY_AUDIO_SETTINGS|READ_MEDIA_AUDIO|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE)$'
# The direct-install capture app (its own package, never on Play): no package name, no
# download (its APK or release name), no intent to it anywhere in a Play build: code, resources or the web copy
# inside. Not the web app's own "sales-xray-capture-setup/1" schema, which is about call capture settings.
capture_app='in\.salesxray\.capture|com\.authorityclosers\.salesxray\.capture|sales-?xray-capture(\.apk|-latest|-android|-[0-9])|SalesXRayCapture'

failed=0
found=$(declared | grep -E "$banned" || true)
if [ -n "$found" ]; then echo "::error::The Play bundle declares: $found"; failed=1; fi
if [ "$mode" = "--no-call-log" ]; then
  found=$(declared | grep -E "$call_log_sms" || true)
  if [ -n "$found" ]; then echo "::error::The Play bundle without call history declares: $found"; failed=1; fi
  python3 "$(dirname "$0")/dialer_package.py" "$aab" "$out" "$AAPT2"
  python3 "$(dirname "$0")/dialer-classes.py" "$aab" "$out" "${4:-}"
  python3 - "$aab" "$out" <<'PYTHON'
import pathlib, re, sys, xml.etree.ElementTree as ET, zipfile
bundle, out = sys.argv[1], pathlib.Path(sys.argv[2])
root = ET.parse(out / "bundle-manifest.xml").getroot()
namespace = "{http://schemas.android.com/apk/res/android}"
names = {e.get(namespace+"name") for e in root if e.tag.startswith("uses-permission")}
apk = set(re.findall(r"uses-permission[^:]*: name='([^']+)'", (out / "apk-permissions.txt").read_text()))
allowed = {"android.permission." + item for item in (
    "ACCESS_NETWORK_STATE INTERNET POST_NOTIFICATIONS VIBRATE WAKE_LOCK"
).split()} | {"com.google.android.c2dm.permission.RECEIVE", root.get("package") + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"}
if names - allowed:
    sys.exit("Unexpected permissions: " + ", ".join(sorted(names - allowed)))
if names != apk or "android.permission.INTERNET" not in names:
    sys.exit("Missing or inconsistent permission reports")
app = root.find("application")
if not app.get(namespace+"name", "").endswith(".DialerApplication") or app.get(namespace+"allowBackup") != "false":
    sys.exit("Unexpected application or backup setting")
if any(node.get(namespace+"name", "").endswith(("FirebaseInitProvider", "FacebookInitProvider")) for node in app):
    sys.exit("Unexpected automatic SDK startup")
metadata = {node.get(namespace+"name"): node.get(namespace+"value") for node in app.findall("meta-data")}
for setting, value in {
    "firebase_messaging_auto_init_enabled": "false",
    "firebase_analytics_collection_deactivated": "true",
    "com.facebook.sdk.AutoLogAppEventsEnabled": "false",
    "com.facebook.sdk.AdvertiserIDCollectionEnabled": "false",
}.items():
    if metadata.get(setting) != value:
        sys.exit("Unexpected SDK setting " + setting)
for component in app:
    if component.get(namespace+"name", "").endswith((".CaptureTriggerJob", ".AfterCallJob", ".CaptureAgainReceiver",
        ".CaptureUndoReceiver", ".CallRecorderService", ".AppRecorder", "com.facebook.CustomTabActivity")) or component.get(namespace+"foregroundServiceType"):
        sys.exit("Unexpected recording component")
for archive, prefix in [(bundle, "base/"), (out / "universal.apk", "")]:
    with zipfile.ZipFile(archive) as z:
        web = prefix + "assets/web/"
        pages = {name[len(web):] for name in z.namelist() if name.startswith(web) and name.endswith(".html")}
        expected = {"index.html"} | {page + "/index.html" for page in (
            "dashboard leads settings analysis/calls calls login organisation/invites help/your-data "
            "privacy terms contact data-deletion account-closed").split()}
        if pages != expected:
            sys.exit("Unexpected page set: " + str(sorted(pages ^ expected)))
        navigation = {name[len(web):] for name in z.namelist() if name.startswith(web) and name.endswith(".txt")}
        if navigation != {page[:-5] + ".txt" for page in expected}:
            sys.exit("Unexpected navigation data in dialer")
        js = z.read(prefix + "assets/sx-phone.js")
        if b"callLogHealth" not in js or b"unsupported" not in js or any(
            key in js for key in [b"openCalls", b"pickRecordingsFolder", b"autoCaptureSetup"]):
            sys.exit("Wrong phone channel")
        if not any(b"SalesXrayCompany/1" in z.read(name) for name in z.namelist() if name.endswith(".dex")):
            sys.exit("Missing company user agent")
        required = {b"Usage analytics and crash reporting are off", b"Call a lead, then save how it went.", b"How did it go?",
                    b"This version does not read your phone", b"open the lead and log the call by hand."}
        for name in z.namelist():
            if not name.startswith(prefix + "assets/web/") or not name.endswith((".js", ".html")):
                continue
            content = z.read(name)
            if b"company_report_problem" in content or b"bug-report-outbox" in content:
                sys.exit("Unexpected support entry in " + name)
            required = {phrase for phrase in required if phrase not in content}
            if any(phrase in content for phrase in [b"Time away from the app", b"Save calls to leads automatically", b"Calls with leads are logged automatically",
                    b"Call logged automatically from call history", b"Log work calls by themselves",
                    b"Saved to leads automatically", b"log the call by itself", b"Calls made here are logged",
                    b"Calls and recordings log themselves", b"Tap Call on a lead; we log it", b"every call is logged",
                    b"Each call with a lead is saved to that lead by itself", b"Calls from Leads come in by themselves", b"it can check call history in the background"]):
                sys.exit("Automatic call logging copy in " + name)
        if required:
            sys.exit("Missing dialer sign-in or outcome copy")
print("Checked release application, components, permissions, company token and dialer assets")
PYTHON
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
