"""Check native dependencies, embedded manifests and all packaged executables."""

import plistlib
import re
import sys
from pathlib import Path

root = Path(sys.argv[1])
forbidden = re.compile(
    rb"AdSupport\.framework|AppTrackingTransparency|ATTrackingManager|ASIdentifierManager|"
    rb"GoogleMobileAds|GoogleAppMeasurement|FirebaseAnalytics|FirebaseCrashlytics|"
    rb"FIRAnalytics|FBSDK|AppsFlyer|AdjustSdk|BranchSDK|FullStory|Hotjar|"
    rb"ClaritySDK|clarity\.ms|AmplitudeSwift|Mixpanel|PostHog|SessionReplay|"
    rb"google-analytics\.com|googletagmanager\.com|doubleclick\.net|connect\.facebook\.net",
    re.I,
)
for path in root.rglob("*"):
    if not path.is_file():
        continue
    if path.name == "PrivacyInfo.xcprivacy":
        metadata = plistlib.loads(path.read_bytes())
        if metadata.get("NSPrivacyTracking") or metadata.get("NSPrivacyTrackingDomains"):
            sys.exit("Tracking is enabled in a packaged manifest")
        for row in metadata.get("NSPrivacyCollectedDataTypes", []):
            if row.get("NSPrivacyCollectedDataTypeTracking") or any(
                purpose.endswith("Analytics") for purpose in row["NSPrivacyCollectedDataTypePurposes"]
            ):
                sys.exit("Analytics is enabled in a packaged manifest")
    if path.suffix == ".swift" or path.suffix in {".js", ".html", ".mjs", ".dylib"} or path.stat().st_mode & 0o111:
        if forbidden.search(path.read_bytes()):
            sys.exit("Unexpected phone dependency or network destination in " + path.name)
package = (Path(__file__).parents[1] / "App/CapApp-SPM/Package.swift").read_text()
dependencies = re.findall(r'\.package\((?:name|url): "([^"]+)"', package)
if sorted(dependencies) != ["CapacitorApp", "https://github.com/ionic-team/capacitor-swift-pm.git"] or package.count(".package(") != 2:
    sys.exit("Unexpected Swift package dependency")
