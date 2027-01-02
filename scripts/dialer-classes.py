"""Inventory every defined DEX class directly in a checked Android bundle."""
import re
import struct
import sys
from pathlib import Path
from zipfile import ZipFile


def classes(data):
    if not data.startswith(b"dex\n"):
        raise ValueError("Expected a DEX file")

    def word(offset):
        return struct.unpack_from("<I", data, offset)[0]

    # class_def.class_idx -> type_id.descriptor_idx -> string_id.string_data_off
    strings, types = word(60), word(68)
    for index in range(word(96)):
        type_id = word(word(100) + index * 32)
        descriptor = word(types + type_id * 4)
        address = word(strings + descriptor * 4)
        while data[address] & 128:
            address += 1
        start = address + 1
        yield data[start:data.index(0, start)].decode("utf-8", "replace")[1:-1].replace("/", ".")


def inspect(bundle, out, signed=False):
    names = set()
    with ZipFile(bundle) as archive:
        signature = any(re.match(r"^META-INF/.*\.(RSA|DSA|EC|SF)$", name, re.I) for name in archive.namelist())
        if signature != signed:
            sys.exit("Unexpected bundle signature state")
        for path in archive.namelist():
            if path.endswith("/call_recorder_service.xml"):
                sys.exit("Unexpected service resource")
            if path.endswith(".dex"):
                data = archive.read(path)
                names.update(classes(data))
                if any(symbol in data for symbol in (
                    b"Lcom/google/firebase/crashlytics/", b"Landroid/provider/CallLog", b"content://call_log", b"android.permission.READ_CALL_LOG",
                    b"Landroid/media/MediaRecorder;", b"Landroid/media/AudioRecord;", b"Landroidx/work/WorkManager;",
                )):
                    sys.exit("Unexpected phone provider, audio recorder or worker runtime")
    (out / "classes.txt").write_text("\n".join(sorted(names)) + "\n")
    package = "com.authorityclosers.salesxray."
    own = {name[len(package):] for name in names if name.startswith(package)}
    (out / "app-classes.txt").write_text("\n".join(sorted(own)) + "\n")
    expected = {"MainActivity", "DialerApplication", "DialerRoutes", "DialerWebView", "LeadDials", "PhoneBridge", "AppUserAgent", "LocalCopies", "LocalChoice"}
    if expected - own:
        sys.exit("Missing company classes")
    # Pin the reviewed top-level types too, including generated resources and Play helpers.
    reviewed = set("""
        AlertRules AppLinkRules AppUserAgent BuildConfig BundledWeb BundledWebRules DialerRoutes
        ConnectRules DialerApplication DialerWebView Ed25519 FontScale FontScaleRules GoogleSignIn HapticRules Haptics
        LeadAlertService LeadAlerts LeadDials LiveWebRules LocalChoice LocalCopies MainActivity NativeSignIn NativeSignInRules
        NightMode PhoneBridge R ReviewAlertRules SafeArea SessionCookies SignInRules StoreReview
        StoreUpdateRules StoreUpdates SystemBarColors ThemeRules UserAgentRules WebViewStart
    """.split())
    if {name.split("$")[0] for name in own} - reviewed:
        sys.exit("Unreviewed class in the company app")
    forbidden = re.compile(
        r"AfterCall|Audio|AutoCapture|CallCheck|CallLog|CallRecord|CallTracker|Capture|Mic|"
        r"OldCalls|Outcome|PendingCall|PhoneSetup|PickRules|Record|ShareIn|ShareRules|Speech|TrackedCall"
    )
    if any(forbidden.search(name) for name in own):
        sys.exit("Unexpected phone classes")
    print(f"Checked {len(own)} app classes among {len(names)} release classes")


if __name__ == "__main__":
    inspect(sys.argv[1], Path(sys.argv[2]), sys.argv[3:] == ["--signed"])
