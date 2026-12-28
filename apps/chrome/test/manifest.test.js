// Every picture the extension names is there, at the size it is named for.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const file = (name) => readFileSync(new URL(`../${name}`, import.meta.url));

test("each icon has its own size", () => {
  const manifest = JSON.parse(file("manifest.json"));
  const named = [...Object.entries(manifest.icons), ...Object.entries(manifest.action.default_icon)];
  assert.deepEqual(Object.keys(manifest.icons), ["16", "32", "48", "128"]);
  for (const [size, name] of named) {
    const png = file(name);
    assert.deepEqual([png.readUInt32BE(16), png.readUInt32BE(20)], [Number(size), Number(size)], name);
  }
});

test("every script and page the manifest names is in the folder", () => {
  const manifest = JSON.parse(file("manifest.json"));
  for (const name of [manifest.background.service_worker, manifest.action.default_popup, "popup.js", "popup.css", "whatsapp.js"])
    assert.ok(file(name).length > 0, name);
});
