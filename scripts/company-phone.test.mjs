import assert from "node:assert/strict";
import test from "node:test";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";

const script = readFileSync(new URL("../apps/phone/android/app/src/play/assets/sx-phone.js", import.meta.url), "utf8");

function page() {
  const messages = [];
  const window = new EventTarget();
  window.SXPhone = {
    postMessage(raw) {
      const request = JSON.parse(raw);
      messages.push(request);
      this.onmessage({ data: JSON.stringify({ id: request.id, ok: true, result: { v: 1 } }) });
    },
  };
  window.fetch = async (url, options) => ({ status: options.status });
  runInNewContext(script, {
    window, URL, location: new URL("https://example.invalid/dashboard"),
    document: { head: {}, body: {}, createElement: () => ({ getContext: () => null }) },
    history: { pushState() {}, replaceState() {} },
    MutationObserver: class { observe() {} },
    setTimeout() {}, clearTimeout() {}, setInterval() {},
  });
  return { window, messages };
}

test("company bridge starts without scanning and forwards the three history calls", async () => {
  const { window, messages } = page();
  const phone = window.SXPhone;
  assert.equal(window.__sxPhone.openCalls, undefined);
  assert.equal((await phone.callLogHealth()).v, 1);
  await phone.chooseSim("line");
  await phone.checkCallsNow();
  assert.deepEqual(messages.map(m => m.method), ["callLogStatus", "callLogHealth", "chooseSim", "checkCallsNow"]);
  assert.deepEqual(messages[2].args, { id: "line" });
});

test("settings explicitly switches off without a setup request on load", async () => {
  const { window, messages } = page();
  assert.deepEqual(messages.map(m => m.method), ["callLogStatus"]);
  await window.SXPhone.callLogSetup({ on: false });
  assert.equal(messages[1].method, "callLogSetup");
  assert.deepEqual(messages[1].args, { on: false });
});

test("same-origin expiry and logout close the interval and keep approval", async () => {
  const { window, messages } = page();
  const path = "/v1/auth/logout";
  for (const [url, method, status] of [[path, "GET", 204],
    ["https://other.invalid" + path, "POST", 204], ["/v1/auth/login", "POST", 204]]) {
    await window.fetch(url, { method, status });
  }
  assert.equal(messages.length, 1);
  await window.fetch(path, { method: "POST", status: 204 });
  await window.fetch("/v1/me", { method: "GET", status: 401 });
  assert.deepEqual(messages.slice(1).map(m => m.method), ["callLogSignOut", "callLogSignOut"]);
});

test("both flavours await native sign-out even with fetch saved before page injection", async () => {
  const hook = readFileSync(new URL("../apps/phone/android/app/src/main/assets/sx-call-session.js", import.meta.url), "utf8");
  const window = new EventTarget(), messages = [];
  window.top = window;
  window.SXPhone = new EventTarget();
  window.SXPhone.postMessage = raw => {
    const message = JSON.parse(raw);
    messages.push(message.method);
    window.SXPhone.dispatchEvent(Object.assign(new Event("message"), {data: JSON.stringify({id:message.id})}));
  };
  window.fetch = async () => ({ status:204, ok:true });
  runInNewContext(hook, {window, URL, location:new URL("https://example.invalid/"), setTimeout, clearTimeout});
  const saved = window.fetch;
  await saved("/v1/auth/logout", {method:"POST"});
  window.dispatchEvent(new Event("sx:pending-logout"));
  await saved("/v1/context", {method:"POST"});
  assert.deepEqual(messages, ["callLogSignOut", "callLogSignOut", "callLogSession"]);
});

test("an account menu can request a confirmed close directly", async () => {
  const { window, messages } = page();
  await window.SXPhone.callLogSignOut();
  assert.equal(messages.at(-1).method, "callLogSignOut");
  assert.deepEqual(messages.at(-1).args, {});
});

test("Direct ends uploads on sign-out and keeps manual stop through startup", () => {
  const java = name => readFileSync(new URL("../apps/phone/android/app/src/main/java/com/authorityclosers/salesxray/" + name + ".java", import.meta.url), "utf8");
  const bridge = java("PhoneBridge");
  for (const section of [bridge.split('case "callLogSignOut":')[1].split("break;")[0],
    bridge.split("private void pushReset()")[1].split("if (LeadAlerts.token")[0]]) {
    assert.match(section, /BuildConfig\.DIRECT\) AutoCapture\.stop\(activity, CaptureRules\.SIGNED_OUT\)/);
  }
  assert.doesNotMatch(java("MainActivity") + java("AutoCapture"), /AutoCapture\.restoreSoon|comesBack\(/);
  assert.doesNotMatch(java("AfterCall"), /readHistory\(|getContentResolver\(|SystemClock\.sleep/);
});
