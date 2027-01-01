"""Loopback only. Serve the actual export and coordinate raw simctl captures."""
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import os
import re
import subprocess
import sys
from urllib.parse import urlsplit

source = Path(__file__).resolve().parent
web, state, output = map(Path, sys.argv[1:4])
device = sys.argv[4]
fixtures = (source / "fixture.js").read_bytes() + b"\n" + (source / "journey.js").read_bytes()


class Pages(SimpleHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def respond(self, data=b"", kind="text/plain", cookie=False):
        self.send_response(200)
        self.send_header("Content-Type", kind)
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        if cookie:
            self.send_header("Set-Cookie", "fixture=active; Max-Age=600; HttpOnly; SameSite=Strict; Path=/")
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        path = urlsplit(self.path).path
        mode = (state / "mode").read_text().strip()
        if path == "/__logout":
            (state / "second").touch()
            return self.respond()
        if path == "/__done":
            (state / "done").touch()
            return self.respond()
        if re.fullmatch(r"/__(snap|fail)/[a-z0-9-]+", path):
            name = path.split("/")[-1]
            print(mode, name, flush=True)
            target = output / (("failed-" if "fail" in path else "") + name + ".png")
            subprocess.run(["xcrun", "simctl", "io", device, "screenshot", str(target)], check=True)
            if "fail" in path or target.stat().st_size < 30720:
                (state / "failed").touch()
            return self.respond()
        if mode == "seed":
            return self.respond(b"""<!doctype html><script>
                localStorage.setItem('fixture-workspace','fixture');
                setTimeout(() => fetch('/__done'), 1500);
                </script>""", "text/html", cookie=True)
        if path == "/__journey.js":
            return self.respond(fixtures, "text/javascript")
        if path.startswith("/v1/"):
            if path.startswith("/v1/telemetry"):
                (state / "failed").touch()
            return self.send_error(404)
        if path in ["/", "/dashboard", "/dashboard/", "/leads", "/leads/", "/settings", "/settings/", "/login", "/login/"]:
            page = web / (path.strip("/") or "dashboard") / "index.html"
            dark = "true" if (state / "dark").exists() else "false"
            start = f"<script>window.expectDark={dark}</script>".encode()
            if mode == "restart":
                start += b"<script>window.restarted=true</script>"
            if (state / "second").exists():
                start += b"<script>window.second=true</script>"
            if mode == "upgrade":
                if "fixture=active" not in self.headers.get("Cookie", ""):
                    (state / "failed").touch()
                    return self.send_error(403)
                start += b"<script>window.updating=true;sessionStorage.setItem('picture-session','active')</script>"
            html = page.read_bytes().replace(b"<head>", b"<head>" + start + b'<script src="/__journey.js"></script>', 1)
            assert b"/__journey.js" in html
            return self.respond(html, "text/html; charset=utf-8")
        return super().do_GET()


os.chdir(web)
ThreadingHTTPServer(("127.0.0.1", 8765), Pages).serve_forever()
