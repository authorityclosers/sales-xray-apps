// Run only on the disposable phone export after build-web-shell.sh.
import { copyFileSync, mkdirSync, readFileSync, unlinkSync, writeFileSync } from "node:fs";
import { join } from "node:path";
const [platform, output] = process.argv.slice(2);
const manifest = join(output, "sx-web.json");
const web = JSON.parse(readFileSync(manifest, "utf8"));
const invites = ["organisation/invites/index.html", "organisation/invites/index.txt"];
mkdirSync(join(output, "organisation/invites"), { recursive: true });
for (const file of invites) copyFileSync(join(platform, "apps/sales-xray-web/out", file), join(output, file));
const pages = new Set(["index.html", ...[
  "dashboard", "leads", "settings", "analysis/calls", "calls", "login", "organisation/invites",
  "help/your-data", "privacy", "terms", "contact", "data-deletion", "account-closed",
].map(path => path + "/index.html")]);
web.files = [...new Set([...web.files, ...invites])].filter(file => {
  if (pages.has(file) || !/\.(?:html|txt)$/.test(file)) return true;
  if (file.endsWith(".txt") && pages.has(file.replace(/\.txt$/, ".html"))) return true;
  unlinkSync(join(output, file));
  return false;
}).sort();
for (const page of pages) {
  if (!web.files.includes(page)) throw Error("Missing dialer screen " + page);
  const html = readFileSync(join(output, page), "utf8");
  if (!html.includes('data-company-waiting=""') || !html.includes('aria-busy="true"') ||
      html.includes('<p role="status">Opening Sales XRay…</p>'))
    throw Error("Missing company startup screen in " + page);
  if (!html.includes("<head>") || html.search(/<script/i) < html.indexOf("<head>") + 6 ||
      /content-security-policy/i.test(html)) throw Error("Unexpected dialer document " + page);
}
writeFileSync(manifest, JSON.stringify(web));

// Scan all shipped chunks, including lazily loaded and navigation payloads.
const retired = ["sx-writes", "sx-outbox", "sx.chats.out:", "sx-draft:", "sx:typed-by", "sx:task-titles",
  "sx.recents", "sx:recents-of", "sx-after-call-state:", "sx-after-call-pending", "sx-after-call-dialled",
  "sx-after-call-shut", "sx-leads-app-call", "sx-leads-asked-calls", "sx-leads-pending-call",
  "sx.dialer.mirror-off", "sx:leads-cache:v1", "sx-phone-onboarded", "sx.recordingLine.today",
  "sx-fix-recording", "sx.recording-terms.", "sx.capture:", "sx-recordings-later:", "sx-capture-setup:"];
for (const file of web.files) {
  const content = readFileSync(join(output, file));
  for (const key of retired) if (content.includes(key)) throw Error("Earlier store in " + file + ": " + key);
}
