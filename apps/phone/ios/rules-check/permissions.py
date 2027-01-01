"""Check the permission prompts that actually ship, including generated keys."""

import plistlib
import sys
from pathlib import Path

with Path(sys.argv[1]).open("rb") as source:
    plist = plistlib.load(source)

expected = {
    "NSCameraUsageDescription": (
        "Take a photo for your profile or attach one to a chat or problem report."
    ),
    "NSMicrophoneUsageDescription": (
        "Speak a question, record a voice message in a chat or problem report, "
        "or check your microphone during company setup."
    ),
    "NSSpeechRecognitionUsageDescription": (
        "Turn a spoken question into text. You can review and edit the words before you send them."
    ),
}
actual = {key: value for key, value in plist.items() if key.endswith("UsageDescription")}
if actual != expected or plist.get("UIBackgroundModes"):
    sys.exit("Unexpected iPhone permissions, prompts or background modes")

with Path(sys.argv[1]).with_name("PrivacyInfo.xcprivacy").open("rb") as source:
    privacy = plistlib.load(source)
if privacy.get("NSPrivacyAccessedAPITypes") != [] or privacy.get("NSPrivacyTrackingDomains") != []:
    sys.exit("Unexpected required-reason APIs or tracking domains")
