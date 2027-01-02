"""Negative controls for the company package checks."""
from io import BytesIO
import json
import unittest
import xml.etree.ElementTree as ET
from zipfile import ZipFile

import dialer_package as gate
from dialer_package import A


def fixture():
    root = ET.Element("manifest", {"package": "com.authorityclosers.salesxray",
                                  A+"versionName": "1.0.219", A+"versionCode": "100219"})
    ET.SubElement(root, "uses-sdk", {A+"minSdkVersion": "24", A+"targetSdkVersion": "36"})
    app = ET.SubElement(root, "application", {
        A+"name": "com.authorityclosers.salesxray.DialerApplication", A+"allowBackup": "false",
        A+"fullBackupContent": "false", A+"dataExtractionRules": "@xml/data_extraction_rules",
    })
    for tag, name, permission in sorted(gate.EXPORTS):
        item = ET.SubElement(app, tag, {A+"name": name, A+"exported": "true"})
        if permission:
            item.set(A+"permission", permission)
    ET.SubElement(app, "receiver", {A+"exported": "false",
                  A+"name": "com.facebook.CurrentAccessTokenExpirationBroadcastReceiver"})
    return root


class PackageTest(unittest.TestCase):
    def test_one_manifest_change_at_a_time(self):
        reference = "@xml/data_extraction_rules"
        gate.manifest(fixture(), reference)
        for path, field, value in [
            (".", "package", "other"), (".", A+"versionCode", "100220"), (".", A+"versionName", "1.0.220"),
            ("uses-sdk", A+"minSdkVersion", "28"), ("uses-sdk", A+"targetSdkVersion", "35"),
            ("application", A+"usesCleartextTraffic", "true"),
            ("application", A+"allowBackup", "true"), ("application", A+"fullBackupContent", "true"),
            ("application", A+"dataExtractionRules", None), ("application", A+"dataExtractionRules", "@xml/other"),
            ("application/receiver[last()]", A+"exported", "true"),
            ("application/activity", A+"exported", "false"), ("application/activity", A+"permission", "other"),
            ("application/receiver", A+"permission", None), ("application/service", A+"permission", "other"),
        ]:
            with self.subTest(path=path, field=field, value=value):
                root = fixture()
                attrs = root.find(path).attrib
                if value is None:
                    del attrs[field]
                else:
                    attrs[field] = value
                with self.assertRaises(ValueError):
                    gate.manifest(root, reference)
        root = fixture()
        ET.SubElement(root, "uses-feature", {A+"name": "android.hardware.microphone"})
        with self.assertRaisesRegex(ValueError, "required feature"):
            gate.manifest(root, reference)

    def test_each_exclusion(self):
        from pathlib import Path
        rules = Path(__file__).resolve().parents[1] / "apps/phone/android/app/src/main/res/xml/data_extraction_rules.xml"
        gate.backup(ET.parse(rules).getroot())
        for section in ("cloud-backup", "device-transfer"):
            for domain in ("root", "file", "database", "sharedpref", "external"):
                with self.subTest(section=section, domain=domain):
                    root = ET.parse(rules).getroot()
                    root.find(f"{section}/exclude[@domain='{domain}']").set("path", "subset")
                    with self.assertRaisesRegex(ValueError, section):
                        gate.backup(root)

    def test_web_inventory(self):
        def inventory(prefix, files):
            with ZipFile(BytesIO(), "w") as archive:
                for name, content in files:
                    archive.writestr(prefix + "assets/web/" + name, content)
                return gate.web_files(archive, prefix)

        pages = [("index.html", b"home"), ("app.js", b"script")]
        reviewed = inventory("base/", pages)
        self.assertEqual(reviewed, inventory("", reversed(pages)))
        self.assertEqual(reviewed.splitlines()[0].split()[1], b"assets/web/app.js")
        self.assertTrue(reviewed.splitlines()[-1].startswith(b"# total "))
        for changed in [pages[1:], [("index.html", b"edit"), pages[1]], pages + [("extra", b"")]]:
            with self.assertRaisesRegex(ValueError, "web contents"):
                gate.require(inventory("base/", changed) == reviewed, "web contents")

    def test_each_archive(self):
        # Supply the actual compiled bundle resource to exercise the same
        # archive reader without copying DEX or web chunks into the fixtures.
        with ZipFile(self.bundle) as bundle:
            rules = bundle.read("base/" + gate.RULES)

        def check(prefix, sha=gate.WEB, extra=False, exclusions=rules):
            with ZipFile(BytesIO(), "w") as archive:
                if prefix:
                    archive.writestr(prefix + "manifest/AndroidManifest.xml", b"")
                archive.writestr(prefix + gate.RULES, exclusions)
                archive.writestr(prefix + "assets/web/sx-web.json", json.dumps({
                    "sha": sha, "host": "app.salesxray.in", "files": [],
                }))
                if extra:
                    archive.writestr(prefix + "assets/web/extra.js", b"navigator.mediaDevices.getUserMedia()")
                gate.assets(archive, prefix)

        for prefix in ("base/", ""):
            with self.subTest(prefix=prefix):
                check(prefix)
                with self.assertRaisesRegex(ValueError, "web revision"):
                    check(prefix, sha="0"*40)
                with self.assertRaisesRegex(ValueError, "file list"):
                    check(prefix, extra=True)
        with self.assertRaisesRegex(ValueError, "bundle exclusions"):
            check("base/", exclusions=b"")


if __name__ == "__main__":
    import sys
    PackageTest.bundle = sys.argv.pop(1)
    unittest.main()
