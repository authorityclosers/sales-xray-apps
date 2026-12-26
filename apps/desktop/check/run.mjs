// Tries the app with a made-up page on this computer: the number, a notice and what a click on it opens, back and
// forward, the search key, and a sign-in through the browser and back. No live site, no account, no real people.
// desktop.yml runs it on GitHub's machines with the build from check/tauri.check.conf.json.
// Run: node check/run.mjs <the app> <folder for the pictures>
import { execFileSync, spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { appendFileSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import path from "node:path";
import { fileURLToPath } from "node:url";

const [app, folder] = process.argv.slice(2);
const mac = process.platform === "darwin";
const system = mac ? "macos" : "windows";
const here = path.dirname(fileURLToPath(import.meta.url));
const report = path.join(folder, `${system}-check.txt`);
const FLOW = "5b1c0d3e-1111-4222-8333-444455556666";
const CODE = "made-up-code-0123456789";
const CHAT = "/chats#chat=whatsapp:1";

// ------------------------------------------------------------------------------------------------ the made-up site
const events = [];
const asks = [];
const heard = (word, value) => {
  events.push({ word, value });
  console.log(`   ${word} ${JSON.stringify(value)}`);
};
const page = readFileSync(path.join(here, "page.html"));
let challenge;
const site = createServer(async (request, answer) => {
  const url = new URL(request.url, "http://localhost:4173");
  let body = "";
  for await (const part of request) body += part;
  const say = (status, headers, text) => answer.writeHead(status, { "cache-control": "no-store", ...headers }).end(text);
  if (url.pathname === "/next") return say(200, { "content-type": "application/json" }, JSON.stringify(asks.shift() ?? null));
  if (url.pathname === "/said") {
    const { word, value } = JSON.parse(body);
    heard(word, value);
    return say(204, {});
  }
  if (url.pathname === "/v1/auth/google/start") {
    // The person's own browser comes here with the fingerprint the app put on. A page that goes here itself says "same-origin".
    challenge = url.searchParams.get("app_challenge") ?? challenge;
    heard("start", { challenge: url.searchParams.get("app_challenge"), action: url.searchParams.get("action"), from: request.headers["sec-fetch-site"] ?? null });
    return say(200, { "content-type": "text/html" }, "<!doctype html><title>Made-up sign-in</title><h1>Made-up sign-in page</h1>");
  }
  if (url.pathname === "/v1/auth/google/app-exchange") {
    const sent = new URLSearchParams(body);
    const good = request.method === "POST" && sent.get("code") === CODE && createHash("sha256").update(sent.get("verifier") ?? "").digest("base64url") === challenge;
    heard("swap", { good });
    return say(303, { location: `/auth/complete?flow=${FLOW}&auth_result=${good ? "success" : "failed"}`, ...(good && { "set-cookie": "__Host-ac_session=made-up; Path=/; Max-Age=600; Secure; HttpOnly; SameSite=Lax" }) });
  }
  if (url.pathname === "/auth/complete") heard("complete", { result: url.searchParams.get("auth_result"), session: /__Host-ac_session=made-up/.test(request.headers.cookie ?? "") });
  return say(["/", "/leads", "/chats", "/auth/complete"].includes(url.pathname) ? 200 : 404, { "content-type": "text/html" }, page);
});

// ------------------------------------------------------------------------------------------------ this computer
const wait = (ms) => new Promise((done) => setTimeout(done, ms));
const run = (program, ...args) => execFileSync(program, args, { encoding: "utf8", timeout: 60_000, stdio: ["ignore", "pipe", "pipe"] }).trim();
const script = (...args) => (mac ? run("osascript", path.join(here, "mac.applescript"), ...args) : run("powershell", "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", path.join(here, "windows.ps1"), ...args));
const binary = mac ? path.join(app, "Contents/MacOS/sales-xray-desktop") : app;
const start = (...args) => spawn(binary, args, { stdio: "ignore" });
/** The first start as a person does it. */
async function open() {
  if (!mac) return start().pid;
  run("open", "-n", "-a", app);
  for (let left = 150; left > 0; left--) {
    await wait(200);
    try {
      return Number(run("pgrep", "-f", binary).split("\n")[0]);
    } catch {}
  }
  picture("not-started");
  crashes();
  throw new Error("the app did not start within 30 s");
}
/** Where the Mac says a program broke off: the reason and the last calls, nothing about the computer. */
function crashes() {
  const folder = path.join(process.env.HOME, "Library/Logs/DiagnosticReports");
  let names = [];
  try {
    names = readdirSync(folder).filter((name) => name.startsWith("sales-xray-desktop") && name.endsWith(".ips"));
  } catch {}
  if (!names.length) heard("crash", "no report");
  for (const name of names.slice(-2)) {
    const text = readFileSync(path.join(folder, name), "utf8");
    const report = JSON.parse(text.slice(text.indexOf("\n")));
    const calls = (frames = []) => frames.slice(0, 24).map((frame) => `${report.usedImages[frame.imageIndex]?.name} ${frame.symbol ?? frame.imageOffset}`);
    const thread = report.threads[report.faultingThread];
    heard("crash", { exception: report.exception, termination: report.termination, said: report.asi, queue: thread?.queue, thread: thread?.name, calls: calls(thread?.frames), thrown: calls(report.lastExceptionBacktrace) });
  }
}
const runs = (pid) => {
  try {
    return process.kill(pid, 0);
  } catch {
    return false;
  }
};
/** A cookie marked "Secure" is not sent to a plain http page on a Mac, so there the window's own store is looked at. */
const stored = () => mac && ["WebKit", "HTTPStorages"].some((place) => {
  try {
    return run("grep", "-rl", "__Host-ac_session", path.join(process.env.HOME, "Library", place)).includes("salesxray.desktop.check");
  } catch (reason) {
    // "grep" ends with an error when a folder is closed to it, and still names what it found.
    return String(reason.stdout ?? "").includes("salesxray.desktop.check");
  }
});
const picture = (name) => {
  const file = path.join(folder, `${system}-${name}.png`);
  if (mac) run("screencapture", "-x", file);
  else script("picture", file);
};
/** The system hands the link to the app, as a browser does. */
const link = (address) => (mac ? run("open", "-a", app, address) : script("open", address));

// ------------------------------------------------------------------------------------------------ the steps
const NOTICES = "/System/Library/LaunchAgents/com.apple.notificationcenterui.plist";
const lines = [];
let failed = false;
const note = (mark, words) => {
  lines.push(`${mark}  ${words}`);
  console.log(`${mark}  ${words}`);
  writeFileSync(report, `${lines.join("\n")}\n`);
};
/** What the page or the site hears after `from`. */
async function hears(word, fits, from, seconds = 15) {
  for (let left = seconds * 10; left > 0; left--) {
    const found = events.slice(from).find((event) => event.word === word && fits(event.value));
    if (found) return found.value ?? true;
    await wait(100);
  }
  throw new Error(`did not hear "${word}" within ${seconds} s`);
}
const ask = async (word, value) => {
  const from = events.length;
  asks.push({ word, value });
  return (await hears("answer", (answer) => answer.word === word, from)).value;
};
/** `must`: the build fails without it. The rest needs a hand on the screen, which not every machine allows. */
async function step(words, must, does) {
  try {
    await does();
    note("yes", words);
  } catch (reason) {
    if (must) failed = true;
    note(must ? "NO" : "not shown here", `${words}: ${String(reason.message).split("\n").slice(0, 3).join(" ").slice(-1800)}`);
  }
}
const same = (is, should) => {
  if (JSON.stringify(is) !== JSON.stringify(should)) throw new Error(`${JSON.stringify(is)} instead of ${JSON.stringify(should)}`);
};
const waits = {
  signedIn: true,
  waiting: 3,
  dark: false,
  chats: [
    { name: "Asha Rao", said: "Is the flat still free?", since: "4 min", open: CHAT },
    { name: "Ravi Kulkarni", said: "Please send the price", since: "20 min", open: "/chats#chat=whatsapp:2" },
    { name: "Meera Shah", said: "Can we visit on Sunday?", since: "1 h", open: "/chats#chat=whatsapp:3" },
  ],
  next: { name: "Sunil Jadhav", what: "Send the price list", due: "11:00 am", late: false, open: "/leads" },
};

await new Promise((ready) => site.listen(4173, "localhost", ready));
if (mac) {
  // GitHub's Macs come with the notices switched off. This one is thrown away afterwards.
  try {
    run("launchctl", "load", "-w", NOTICES);
  } catch (reason) {
    heard("notices", String(reason.stderr).trim());
  }
  await wait(5000);
}
// Some faults show in one start out of many.
await step("ten starts one after the other, and the app stays", true, async () => {
  let gone = 0;
  for (let n = 0; n < 10; n++) {
    const one = await open().catch(() => 0);
    await wait(3000);
    if (one && runs(one)) process.kill(one);
    else gone++;
    for (let left = 50; left > 0 && one && runs(one); left--) await wait(100);
  }
  if (gone && mac) crashes();
  same(gone, 0);
});
events.length = 0;
const first = await open();

await step("the page opens and the app answers it", true, async () => {
  await hears("at", (place) => place === "/", 0, 40);
  same((await ask("about")).system, mac ? "mac" : "windows");
});
await step("three chats wait: the number is given to the icon", true, async () => {
  await ask("state", waits);
  await wait(3000);
});
// A Mac asks the person once whether this app may show notices and a number on the Dock.
if (mac) {
  picture("question");
  await step("the Mac's own question about notices is answered with Allow", false, async () => script("allow"));
  try {
    heard("system", run("/bin/sh", "-c", "pgrep -lf NotificationCenter; log show --last 1m --style compact --predicate 'process == \"usernoted\" OR process == \"NotificationCenter\"' | grep -i salesxray | tail -12 | cut -c1-260"));
  } catch {}
  await wait(2000);
}
picture("number");
await step("back and forward", false, async () => {
  for (const place of ["/leads", "/chats"]) {
    const from = events.length;
    await ask("go", place);
    await hears("at", (at) => at === place, from);
    await wait(500);
  }
  for (const [key, place] of [["back", "/leads"], ["forward", "/chats"]]) {
    const from = events.length;
    script(key, String(first));
    await hears("at", (at) => at === place, from);
  }
});
await step("the search key", false, async () => {
  const from = events.length;
  script("search", String(first));
  await hears("hears", (word) => word.search === true, from);
});
await step("the window is put away and the app goes on", false, async () => {
  const from = events.length;
  script("close", String(first));
  await hears("hears", (word) => word.front === false, from);
  same(runs(first), true);
});
await step("a notice is taken", true, async () => {
  same(await ask("notice", { key: "check-1", title: "Asha Rao", body: "Is the flat still free?", open: CHAT }), true);
  await wait(2500);
  picture("notice");
});
await step("a click on the notice opens its chat", !mac, async () => {
  const from = events.length;
  try {
    script("notice", "Asha Rao", path.join(folder, `${system}-notices.png`));
    await hears("hears", (word) => word.open === CHAT, from);
  } finally {
    await wait(1000);
    picture("notice-opened");
  }
});
// The notices lie over the pictures that follow.
if (mac) try { run("launchctl", "unload", NOTICES); } catch {}
await step("a sign-in opens in the browser, and the window says so", true, async () => {
  const from = events.length;
  await ask("go", `/v1/auth/google/start?action=authenticate&return_path=${encodeURIComponent(`/auth/complete?flow=${FLOW}`)}`);
  same((await hears("start", (asked) => asked.challenge, from, 90)).challenge.length, 43);
  await wait(5000);
  start();
  await wait(2500);
  picture("sign-in");
});
await step("the way back signs in: the code is swapped with the app's own word", true, async () => {
  const from = events.length;
  link(`com.authorityclosers.salesxray:/auth/return#code=${CODE}`);
  same(await hears("swap", () => true, from), { good: true });
  same((await hears("complete", () => true, from)).result, "success");
  await wait(1500);
  picture("signed-in");
});
if (events.some((event) => event.word === "start" && !event.value.challenge)) note("seen", "the window asked for the sign-in address once as well, before the app stopped it; that answer is not used");
await step("the session is in the window", !mac, async () => {
  if (events.findLast((event) => event.word === "complete")?.value.session) return;
  for (let left = 10; left > 0 && !stored(); left--) await wait(1000);
  same(stored(), true);
});
await step("the panel shows who waits", true, async () => {
  await ask("state", waits);
  start("--panel");
  await wait(4000);
  picture("panel-waits");
});
await step("the app is still the first one", true, async () => same(runs(first), true));

if (runs(first)) process.kill(first);
site.close();
site.closeAllConnections();
appendFileSync(report, `\n${events.map(({ word, value }) => `${word} ${JSON.stringify(value)}`).join("\n")}\n`);
process.exit(failed ? 1 : 0);
