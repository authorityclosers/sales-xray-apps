"""Use the emulator's development package name for the offline WebView test."""
from pathlib import Path
from zipfile import ZipFile
import hashlib
import sys

source, target = map(Path, sys.argv[1:])
assert hashlib.sha256(source.read_bytes()).hexdigest() == "54f349134a63d15d0790b391f9463ed73900c26e49b1b79fe55899fb766f65e6"
# Match the application ID in the manifest and resource table. Keep class names, DEX,
# resources and both native engines intact. This package stays on the test VM.
old = "org.bromite.webview\0".encode("utf-16le")
new = "com.android.webview\0".encode("utf-16le")
with ZipFile(source) as original, ZipFile(target, "w") as output:
    for info in original.infolist():
        if info.filename.startswith("META-INF/"):
            continue
        data = original.read(info)
        if info.filename in {"AndroidManifest.xml", "resources.arsc"}:
            assert len(old) == len(new) and data.count(old) == (3 if info.filename == "resources.arsc" else 1)
            data = data.replace(old, new)
        output.writestr(info.filename, data, compress_type=info.compress_type, compresslevel=1)
