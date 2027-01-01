"""Validate the platform revision used by the installed company journey."""
from pathlib import Path
import sys

app = Path(sys.argv[1]) / "apps/sales-xray-web/app"
checks = {
    "clarity.tsx": ["if (isCompanyApp() || isIPhoneApp("],
    "telemetry.ts": ["if (isCompanyApp() || !this.enabled || this.off) return;",
                     "if (isCompanyApp()) return false;", "if (isCompanyApp() || this.off ||"],
    "account-auth.tsx": ['offered("apple")', 'offered("google")', "appleMissingOnIPhone"],
    "shell/company-work.tsx": ["DeleteAccountRow", "/organisation/invites", "/privacy", "/terms",
                               "/data-deletion", "/contact", "/leads?view=follow_ups"],
    "leads/lead-sheet.tsx": ['data-sx-feature="lead_log_call"'],
}
for path, markers in checks.items():
    text = (app / path).read_text()
    if not all(marker in text for marker in markers):
        sys.exit("Check the company integration in " + path)
