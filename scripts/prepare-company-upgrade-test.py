"""Pace the pinned update fixture at Android notification boundaries.

Only the old instrumentation APK changes. Keep every assertion, including the
notification timestamp comparison, and wait for the expected text before it.
"""
from pathlib import Path

source = Path("app/src/androidTestPlay/java/com/authorityclosers/salesxray/CompanyJourneyTest.java")
fixture = source.read_text()
for change in ("f.sendCode = code;", "f.bookCode = code;"):
    assert fixture.count(change) == 1
    fixture = fixture.replace(change, "SystemClock.sleep(750);\n            " + change)
marker = "        long first = statusNotice();"
assert fixture.count(marker) == 1
fixture = fixture.replace(marker, '        CompanyNotice.await(c, "other_company");\n' + marker)
shared = Path(__file__).resolve().parents[1] / "apps/phone/android" / source.with_name("CompanyNotice.java")
source.with_name(shared.name).write_text(shared.read_text())
source.write_text(fixture)
