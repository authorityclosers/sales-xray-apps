"""Inventory every defined DEX class directly in an unsigned Android bundle."""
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


def inspect(bundle, out):
    names = set()
    with ZipFile(bundle) as archive:
        for path in archive.namelist():
            if re.match(r"^META-INF/.*\.(RSA|DSA|EC|SF)$", path, re.I):
                sys.exit("Expected an unsigned bundle")
            if path.endswith(("/call_recorder_service.xml", "/file_paths.xml")) and "call_recorder" in path:
                sys.exit("Unexpected service resource")
            if path.endswith(".dex"):
                data = archive.read(path)
                names.update(classes(data))
                if b"Landroid/provider/CallLog" in data or b"content://call_log" in data:
                    sys.exit("Unexpected call provider")
    (out / "classes.txt").write_text("\n".join(sorted(names)) + "\n")
    package = "com.authorityclosers.salesxray."
    own = {name[len(package):] for name in names if name.startswith(package)}
    (out / "app-classes.txt").write_text("\n".join(sorted(own)) + "\n")
    expected = {"MainActivity", "DialerApplication", "LeadDials", "PhoneBridge", "AppUserAgent"}
    if expected - own:
        sys.exit("Missing company classes")
    forbidden = re.compile(
        r"AfterCall|Audio|AutoCapture|CallCheck|CallLog|CallRecord|CallTracker|Capture|Mic|"
        r"OldCalls|Outcome|PendingCall|PhoneSetup|PickRules|Record|ShareIn|ShareRules|Speech|TrackedCall"
    )
    if any(forbidden.search(name) for name in own):
        sys.exit("Unexpected phone classes")
    print(f"Checked {len(own)} app classes among {len(names)} release classes")


if __name__ == "__main__":
    inspect(sys.argv[1], Path(sys.argv[2]))
