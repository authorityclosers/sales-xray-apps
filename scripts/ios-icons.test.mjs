// The iPhone's icon and opening screen are the ones make-icons.mjs draws now. Run: node --test scripts/ios-icons.test.mjs
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import test from "node:test";

const phone = new URL("../apps/phone/", import.meta.url);
const read = (file) => readFileSync(new URL(file, phone));
const sha256 = (data) => createHash("sha256").update(data).digest("hex");
const noted = JSON.parse(read("scripts/ios-icons.json"));
const again = "Run make-icons.mjs and commit every iPhone file it writes.";

test("the images were drawn from today's drawings", () => {
  const script = read("scripts/make-icons.mjs").toString();
  const drawing = (name) => JSON.parse(script.match(new RegExp(`^const ${name} = (".*");$`, "m"))[1]);
  assert.equal(sha256(drawing("SQUARE") + drawing("SPLASH_SQUARE")), noted.drawings, again);
});

test("the committed images are the drawn ones", () => {
  assert.equal(Object.keys(noted.files).length, 4);
  for (const [file, hash] of Object.entries(noted.files))
    assert.equal(sha256(read(`ios/App/App/Assets.xcassets/${file}`)), hash, `${file}: ${again}`);
});

test("the icon is 1024 x 1024 with no transparency, as Apple asks", () => {
  const png = read("ios/App/App/Assets.xcassets/AppIcon.appiconset/AppIcon-512@2x.png");
  assert.deepEqual([png.readUInt32BE(16), png.readUInt32BE(20), png[25]], [1024, 1024, 2]);
});
