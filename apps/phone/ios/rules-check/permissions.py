"""Check the permission prompts that actually ship, including generated keys."""

import plistlib
import sys
from pathlib import Path

with Path(sys.argv[1]).open("rb") as source:
    plist = plistlib.load(source)

expected = {}
actual = {key: value for key, value in plist.items() if key.endswith("UsageDescription")}
if actual != expected or plist.get("UIBackgroundModes"):
    sys.exit("Unexpected iPhone permissions, prompts or background modes")

with Path(sys.argv[1]).with_name("PrivacyInfo.xcprivacy").open("rb") as source:
    privacy = plistlib.load(source)
if privacy.get("NSPrivacyAccessedAPITypes") != [] or privacy.get("NSPrivacyTrackingDomains") != []:
    sys.exit("Unexpected required-reason APIs or tracking domains")

with (Path(__file__).parents[1] / "App/App/PrivacyInfo.xcprivacy").open("rb") as source:
    if privacy != plistlib.load(source):
        sys.exit("The packaged privacy manifest differs from the source")
if privacy.get("NSPrivacyTracking") is not False:
    sys.exit("Unexpected tracking setting")
for row in privacy["NSPrivacyCollectedDataTypes"]:
    if row["NSPrivacyCollectedDataTypeTracking"] or any(
        purpose.endswith("Analytics") for purpose in row["NSPrivacyCollectedDataTypePurposes"]
    ):
        sys.exit("Unexpected analytics or tracking purpose")
