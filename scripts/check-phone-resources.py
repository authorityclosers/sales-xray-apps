"""Check both the packaged resource table and XML in each Android application."""
from pathlib import Path
import sys
import zipfile

for filename in sys.argv[1:]:
    path = Path(filename)
    direct = path.name.startswith("app-direct-")
    bundle = path.suffix == ".aab"
    with zipfile.ZipFile(path) as archive:
        table = archive.read("base/resources.pb" if bundle else "resources.arsc")
        resources = {
            "call_recorder_service.xml": any(
                name.endswith("/xml/call_recorder_service.xml") for name in archive.namelist()
            )
        }
        for key in ("call_recorder_summary", "call_recorder_description", "call_recorder_service"):
            resources[key] = any(key.encode(encoding) in table for encoding in ("utf-8", "utf-16le"))
        for name, present in resources.items():
            if present != direct:
                raise SystemExit(f"Unexpected resource inventory for {path.name} at {name}")
        print(f"Verified resource inventory for {path.name}")
