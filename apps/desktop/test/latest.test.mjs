import assert from "node:assert/strict";
import test from "node:test";
import { lists } from "../scripts/latest.mjs";

const about = { version: "0.1.52", repository: "authorityclosers/sales-xray-apps", tag: "sales-xray-desktop-latest", at: "2026-12-26T06:00:00.000Z" };
const read = (name) => `signature of ${name}\n`;

test("each system gets a list of its own, with the address GitHub gives the file", () => {
  const [mac, windows] = lists(["Sales XRay.app.tar.gz", "Sales XRay.app.tar.gz.sig", "Sales XRay_0.1.52_x64-setup.exe", "Sales XRay_0.1.52_x64-setup.exe.sig", "Sales XRay_0.1.52_x64_en-US.msi", "Sales XRay_0.1.52_x64_en-US.msi.sig"], read, about);
  assert.equal(mac.name, "latest-darwin.json");
  assert.deepEqual(Object.keys(mac.list.platforms), ["darwin-aarch64", "darwin-x86_64"]);
  assert.equal(mac.list.platforms["darwin-aarch64"].url, "https://github.com/authorityclosers/sales-xray-apps/releases/download/sales-xray-desktop-latest/Sales.XRay.app.tar.gz");
  assert.equal(windows.name, "latest-windows.json");
  assert.equal(windows.list.version, "0.1.52");
  assert.equal(windows.list.platforms["windows-x86_64"].signature, "signature of Sales XRay_0.1.52_x64-setup.exe.sig");
  assert.match(windows.list.platforms["windows-x86_64-msi"].url, /Sales\.XRay_0\.1\.52_x64_en-US\.msi$/);
});

test("no signature, no list; the Dev app is never in it", () => {
  assert.deepEqual(lists(["Sales XRay_0.1.52_x64-setup.exe"], read, about), []);
  assert.deepEqual(lists(["Sales XRay Dev_0.1.52_x64-setup.exe", "Sales XRay Dev_0.1.52_x64-setup.exe.sig", "Sales XRay Dev.app.tar.gz", "Sales XRay Dev.app.tar.gz.sig"], read, about), []);
  assert.throws(() => lists(["Sales XRay.app.tar.gz", "Sales XRay.app.tar.gz.sig"], () => "", about), /empty/);
});
