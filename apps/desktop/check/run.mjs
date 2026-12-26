// Tries the app with a made-up page on this computer: no network, the number, a notice and what a click on it opens, back
// and forward, the search key, a payment with a second window, and a sign-in through the browser and back. No live site, no account, no real people.
// desktop.yml runs it on GitHub's machines with the build from check/tauri.check.conf.json.
// Run: node check/run.mjs <the app> <folder for the pictures>
import { execFileSync, spawn } from "node:child_process";
import { createHash } from "node:crypto";
import { appendFileSync, readdirSync, readFileSync, writeFileSync } from "node:fs";
import { createServer } from "node:http";
import { createServer as createLine } from "node:net";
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
/** The live site has such rules too. They shut the app's quick way to the page, so its other way is what gets tried. */
const RULES = "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self'; frame-src 'self' http://localhost:4174; object-src 'none'; frame-ancestors 'none'; form-action 'self'";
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
  return say(["/", "/leads", "/chats", "/auth/complete"].includes(url.pathname) ? 200 : 404, { "content-type": "text/html", "content-security-policy": RULES }, page);
});
/** A made-up payment, in a frame from another address, that shows its bank in a second window as the real one does. */
const PAY = `<!doctype html><p>Made-up payment</p><script>
const tell = (word) => parent.postMessage(word, "*");
addEventListener("focus", () => tell({ ready: true }), { once: true });
addEventListener("keydown", () => {
  const bank = window.open("", "popup_1", "width=700,height=480,left=160,top=120");
  tell({ window: Boolean(bank), named: !String(window.open).includes("native") });
  if (!bank) {
    const tries = [["http://localhost:4174/bank", "p2", "width=300"], ["about:blank#payment", "p3"], ["about:blank#payment"], ["http://localhost:4174/pay"]].map((all) => Boolean(window.open(...all)));
    setTimeout(() => tell({ tries: tries.join() }), 2000);
    return;
  }
  bank.document.write("<p>One moment</p>");
  addEventListener("message", ({ data, source }) => {
    if (source !== bank || !data.paid) return;
    bank.close();
    setTimeout(() => tell({ paid: data.paid, closed: bank.closed }), 1000);
  });
  const form = Object.assign(document.createElement("form"), { method: "POST", action: "/bank", target: "popup_1" });
  form.append(Object.assign(document.createElement("input"), { name: "amount", value: "499" }));
  document.documentElement.append(form);
  form.submit();
}, { once: true });
</script>`;
const BANK = `<!doctype html><title>Made-up bank</title><h1>Made-up bank</h1><p>No real money.</p><script>setTimeout(() => opener.postMessage({ paid: "499" }, "*"), 6000)</script>`;
const till = createServer(async (request, answer) => {
  let body = "";
  for await (const part of request) body += part;
  if (request.url === "/bank") heard("bank", { method: request.method, amount: new URLSearchParams(body).get("amount") });
  answer.writeHead(200, { "content-type": "text/html" }).end(request.url === "/bank" ? BANK : PAY);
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
  run("open", "-n", "--stderr", "/tmp/sx-check.log", "-a", app);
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
    note(must ? "NO" : "not shown here", `${words}: ${String(reason.message).split("\n").join(" ").slice(-1800)}`);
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

/** Ends a try and waits until it is gone. */
async function end(one) {
  if (runs(one)) process.kill(one);
  for (let left = 50; left > 0 && runs(one); left--) await wait(100);
}
await new Promise((ready) => till.listen(4174, "localhost", ready));
if (mac) {
  // GitHub's Macs come with the notices switched off. This one is thrown away afterwards.
  try {
    run("launchctl", "load", "-w", NOTICES);
  } catch (reason) {
    heard("notices", String(reason.stderr).trim());
  }
  await wait(5000);
  // The Mac's own notices would lie over the pictures.
  try {
    for (let n = 0; n < 4; n++) {
      script("clear");
      await wait(1000);
    }
  } catch {}
}
await step("without a network, and with one that gives nothing, the app waits quietly and then opens by itself", true, async () => {
  const one = await open();
  try {
    await wait(9000);
    picture("no-internet");
    // A line that is taken and then dropped: the Wi-Fi of a hotel before its own sign-in.
    const line = createLine((socket) => socket.on("error", () => {}).destroy());
    await new Promise((ready) => line.listen(4173, "localhost", ready));
    await wait(mac ? 42_000 : 15_000);
    picture("no-page");
    same(runs(one), true);
    await new Promise((done) => line.close(done));
    const from = events.length;
    await new Promise((ready) => site.listen(4173, "localhost", ready));
    await hears("at", (place) => place === "/", from, 60);
  } finally {
    await end(one);
  }
});
if (!site.listening) await new Promise((ready) => site.listen(4173, "localhost", ready));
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
  // A Mac takes it away again after five seconds.
  await wait(mac ? 1000 : 2500);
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
await step("a payment opens its bank in a second window, gets its answer and closes it", true, async () => {
  const from = events.length;
  await ask("pay");
  await hears("pay", (word) => word.ready, from);
  script("yes", String(first));
  const word = await hears("pay", (word) => "window" in word, from);
  if (!word.window) {
    await wait(5000);
    picture("payment-no");
    if (mac) {
      heard("log", { said: readFileSync("/tmp/sx-check.log", "utf8") });
      heard("system", { said: run("bash", "-c", `log show --last 1m --info --predicate 'process CONTAINS "sales-xray" OR process CONTAINS "WebContent"' | grep -iE 'createNewPage|new page|window|popup|exception' | tail -40 | cut -c1-300`) });
    }
  }
  same(word, { window: true, named: true });
  same(await hears("bank", () => true, from), { method: "POST", amount: "499" });
  await wait(2500);
  picture("payment");
  same(await hears("pay", (word) => "paid" in word, from), { paid: "499", closed: true });
  await wait(1500);
  picture("payment-done");
  if (mac) same(script("windows", String(first)), "1");
});
await step("a question of the page is asked and answered", true, async () => {
  const from = events.length;
  asks.push({ word: "ask", value: "Some calls are not sent yet. Sign out anyway?" });
  await wait(3000);
  picture("asks");
  script("yes", String(first));
  same((await hears("answer", (answer) => answer.word === "ask", from)).value, true);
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
await step("signed out: the number, the names and the notices are gone", true, async () => {
  await ask("state", { signedIn: false, dark: false });
  await wait(1500);
  picture("signed-out");
});
if (mac)
  await step("the page may print", true, async () => {
    await ask("print");
    await wait(4000);
    picture("print");
  });
await step("the app is still the first one", true, async () => same(runs(first), true));

if (runs(first)) process.kill(first);
for (const one of [site, till]) {
  one.close();
  one.closeAllConnections();
}
appendFileSync(report, `\n${events.map(({ word, value }) => `${word} ${JSON.stringify(value)}`).join("\n")}\n`);
process.exit(failed ? 1 : 0);
