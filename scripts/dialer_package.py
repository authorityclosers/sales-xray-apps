"""Compare the bundle and the generated universal APK with the company release."""
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
import xml.etree.ElementTree as ET
from zipfile import ZipFile

ANDROID = "http://schemas.android.com/apk/res/android"
A = "{" + ANDROID + "}"
PACKAGE = "com.authorityclosers.salesxray"
WEB = "21cd615c64a0b0bef2637a7714fbb7e56395840a"
RULES = "res/xml/data_extraction_rules.xml"
# Compiled proto XML of the reviewed exclusions. Also decode and check the
# resource actually referenced in the generated APK, independently below.
BUNDLE_RULES_SHA256 = "e299d643a923d2d416a5f3961e6dd03bb47a24f219dfff5770fbc52a6b06eab8"
EXPORTS = {
    ("activity", PACKAGE + ".MainActivity", None),
    ("receiver", "androidx.profileinstaller.ProfileInstallReceiver", "android.permission.DUMP"),
    ("receiver", "com.google.firebase.iid.FirebaseInstanceIdReceiver", "com.google.android.c2dm.permission.SEND"),
    ("service", "com.google.android.gms.auth.api.signin.RevocationBoundService",
     "com.google.android.gms.auth.api.signin.permission.REVOCATION_NOTIFICATION"),
}


def require(ok, field):
    if not ok:
        raise ValueError("Unexpected " + field)


def manifest(root, reference):
    require(root.tag == "manifest" and root.get("package") == PACKAGE, "package")
    require(root.get(A+"versionName") == "1.0.219", "version name")
    require(root.get(A+"versionCode") == "100219" and root.get(A+"versionCodeMajor", "0") == "0", "version code")
    sdk, = root.findall("uses-sdk")
    require(sdk.get(A+"minSdkVersion") == "24", "minimum SDK")
    require(sdk.get(A+"targetSdkVersion") == "36", "target SDK")
    require(all(f.get(A+"required") == "false" for f in root.findall("uses-feature")), "required feature")
    app, = root.findall("application")
    require(app.get(A+"name") == PACKAGE + ".DialerApplication", "application")
    require(app.get(A+"usesCleartextTraffic", "false") == "false", "cleartext setting")
    require(app.get(A+"allowBackup") == "false", "allowBackup")
    require(app.get(A+"fullBackupContent") == "false", "fullBackupContent")
    require(app.get(A+"dataExtractionRules") == reference, "dataExtractionRules")
    require(app.get(A+"permission") is None, "application permission")
    exports = []
    for item in app:
        if item.tag not in ("activity", "activity-alias", "receiver", "service", "provider"):
            continue
        exported = item.get(A+"exported")
        if exported is None and item.find("intent-filter") is None:
            continue  # No filter, target SDK 36. Private by default.
        require(exported in ("true", "false"), "component visibility")
        if exported == "true":
            exports.append((item.tag, item.get(A+"name"), item.get(A+"permission")))
    require(len(exports) == len(EXPORTS) and set(exports) == EXPORTS, "exported components or permissions")


def backup(root):
    require(root.tag == "data-extraction-rules" and len(root) == 2, "backup sections")
    domains = {"root", "file", "database", "sharedpref", "external"}
    for section in ("cloud-backup", "device-transfer"):
        group, = root.findall(section)
        require(len(group) == len(domains) and {item.get("domain") for item in group} == domains
                and all(item.tag == "exclude" and item.get("path") == "." for item in group), section)


def web_files(archive, prefix):
    base = prefix + "assets/web/"
    names = sorted(n for n in archive.namelist() if n.startswith(base) and not n.endswith("/"))
    require(names and len(set(names)) == len(names), "duplicate or empty web inventory")
    lines = []
    for name in names:
        require("\n" not in name and "\r" not in name, "web path")
        lines.append(f"{hashlib.sha256(archive.read(name)).hexdigest()}  {name[len(prefix):]}\n")
    inventory = "".join(lines).encode()
    return inventory + f"# total {hashlib.sha256(inventory).hexdigest()}\n".encode()


def assets(archive, prefix):
    names = archive.namelist()
    if prefix:
        require([n for n in names if n.endswith("/manifest/AndroidManifest.xml")] ==
                ["base/manifest/AndroidManifest.xml"], "bundle modules")
        require(hashlib.sha256(archive.read(prefix + RULES)).hexdigest() == BUNDLE_RULES_SHA256, "bundle exclusions")
    require([n for n in names if n.endswith("/data_extraction_rules.xml")] == [prefix + RULES], "backup resources")
    web = prefix + "assets/web/"
    index = json.loads(archive.read(web + "sx-web.json"))
    require(index["sha"] == WEB and index["host"] == "app.salesxray.in", "web revision or host")
    require(sorted(n[len(web):] for n in names if n.startswith(web) and not n.endswith("/"))
            == sorted(index["files"] + ["sx-web.json"]), "web file list")


def xmltree(dump):
    """Rebuild the element hierarchy from aapt2's indented XML tree."""
    stack = [(-1, ET.Element("document"))]
    for line in dump.splitlines():
        text = line.lstrip()
        if text.startswith("E: "):
            level = len(line) - len(text)
            while stack[-1][0] >= level:
                stack.pop()
            stack.append((level, ET.SubElement(stack[-1][1], text.split()[1])))
        elif text.startswith("A: "):
            name, value = text[3:].split("=", 1)
            name = name.split("(", 1)[0].replace(ANDROID + ":", A)
            stack[-1][1].set(name, value.split(" (Raw:", 1)[0].strip('"'))
    root, = stack[0][1]
    return root


def inspect(bundle, out, aapt2):
    apk = Path(out) / "universal.apk"

    def dump(*args):
        return subprocess.check_output([aapt2, "dump", *args, apk], text=True)

    with ZipFile(bundle) as archive:
        assets(archive, "base/")
        reviewed = web_files(archive, "base/")
    with ZipFile(apk) as archive:
        assets(archive, "")
        require(web_files(archive, "") == reviewed, "web contents")
    (Path(out) / "web-files.sha256").write_bytes(reviewed)
    manifest(ET.parse(Path(out) / "bundle-manifest.xml").getroot(), "@xml/data_extraction_rules")
    resources = dump("resources")
    ids = re.findall(r"resource (0x[0-9a-f]+) xml/data_extraction_rules\s+\(\) \(file\) res/xml/data_extraction_rules\.xml\b", resources)
    require(len(ids) == 1, "APK backup resource mapping")
    manifest(xmltree(dump("xmltree", "--file", "AndroidManifest.xml")), "@" + ids[0])
    backup(xmltree(dump("xmltree", "--file", RULES)))


if __name__ == "__main__":
    inspect(*sys.argv[1:])
    print("Company release identity, web revisions, exports and backup exclusions verified")
