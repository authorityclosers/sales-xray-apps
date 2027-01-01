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

test("only the confirmed same-origin sign-out switches off", async () => {
  const { window, messages } = page();
  const path = "/v1/auth/logout";
  for (const [url, method, status] of [[path, "POST", 401], [path, "GET", 204],
    ["https://other.invalid" + path, "POST", 204], ["/v1/auth/login", "POST", 204]]) {
    await window.fetch(url, { method, status });
  }
  assert.equal(messages.length, 1);
  await window.fetch(path, { method: "POST", status: 204 });
  assert.equal(messages[1].method, "callLogSetup");
  assert.deepEqual(messages[1].args, { on: false });
});
