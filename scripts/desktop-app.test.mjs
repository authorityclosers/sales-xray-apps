// What the web app needs from its own window on a computer. Run: node --test scripts/desktop-app.test.mjs
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import test from "node:test";

const tauri = new URL("../apps/desktop/src-tauri/", import.meta.url);
const read = (file) => readFileSync(new URL(file, tauri), "utf8");
const live = JSON.parse(read("tauri.conf.json"));
const dev = JSON.parse(read("tauri.dev.conf.json"));

/** The text of a key in a property list. */
const text = (plist, key) => plist.match(new RegExp(`<key>${key}</key>\\s*<string>([^<]+)</string>`))?.[1];

test("files and lead cards can be dragged inside the window", () => {
  // Tauri keeps drops for itself unless told not to; the pages have their own.
  for (const config of [live, dev]) for (const window of config.app.windows) assert.equal(window.dragDropEnabled, false, window.title);
});

test("the Mac app may use the microphone, in the same words as the iPhone app", () => {
  const iphone = readFileSync(new URL("../apps/phone/ios/App/App/Info.plist", import.meta.url), "utf8");
  const words = text(read("Info.plist"), "NSMicrophoneUsageDescription");
  assert.ok(words);
  assert.equal(words, text(iphone, "NSMicrophoneUsageDescription"));
  const allowed = read(live.bundle.macOS.entitlements);
  assert.deepEqual([...allowed.matchAll(/<key>([^<]+)<\/key>\s*<true\/>/g)].map((m) => m[1]), ["com.apple.security.device.audio-input"]);
});

test("every icon the installers name is there", () => {
  for (const icon of live.bundle.icon) assert.ok(existsSync(new URL(icon, tauri)), icon);
  assert.ok(live.bundle.icon.some((icon) => icon.endsWith(".icns")) && live.bundle.icon.some((icon) => icon.endsWith(".ico")));
});

test("the window opens Sales XRay over https and nothing else", () => {
  assert.equal(new URL(live.app.windows[0].url).origin, "https://app.salesxray.in");
  assert.equal(new URL(dev.app.windows[0].url).protocol, "https:");
});
