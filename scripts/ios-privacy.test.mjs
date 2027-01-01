// The iPhone's privacy manifest and the App Privacy table in APP-STORE.md say the same. Run: node --test scripts/ios-privacy.test.mjs
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const phone = new URL("../apps/phone/", import.meta.url);
const read = (file) => readFileSync(new URL(file, phone), "utf8");
const manifest = read("ios/App/App/PrivacyInfo.xcprivacy");
const TYPE = "NSPrivacyCollectedDataType";

/** Apple's name in the table, and its key in the manifest. */
const KEYS = {
  Name: "Name",
  "Email Address": "EmailAddress",
  "Phone Number": "PhoneNumber",
  "Other Financial Info": "OtherFinancialInfo",
  "User ID": "UserID",
  "Photos or Videos": "PhotosorVideos",
  "Customer Support": "CustomerSupport",
  "Other User Content": "OtherUserContent",
};

const collected = Object.fromEntries(
  [...manifest.matchAll(new RegExp(`<key>${TYPE}</key>\\s*<string>${TYPE}(\\w+)</string>([\\s\\S]*?)</array>`, "g"))].map(
    ([, kind, rest]) => [
      kind,
      {
        purposes: [...rest.matchAll(/Purpose([A-Z]\w+)<\/string>/g)].map(([, purpose]) => purpose).sort(),
        linked: new RegExp(`${TYPE}Linked</key>\\s*<true/>`).test(rest),
        tracking: !new RegExp(`${TYPE}Tracking</key>\\s*<false/>`).test(rest),
      },
    ],
  ),
);

const table = read("APP-STORE.md")
  .split("## App Privacy")[1]
  .split("\n## ")[0]
  .split("\n")
  .filter((line) => /^\| (Contact Info|Financial Info|Identifiers|User Content|Usage Data|Diagnostics) \|/.test(line))
  .map((line) => line.split("|").map((cell) => cell.trim()));

test("both list the same data types", () => {
  assert.deepEqual(Object.keys(collected).sort(), table.map(([, , type]) => KEYS[type]).sort());
  assert.equal(Object.keys(collected).length, 8);
  assert.deepEqual(Object.keys(collected).sort(), Object.values(KEYS).sort());
  assert.equal((manifest.match(/<key>NSPrivacyCollectedDataType<\/key>/g) ?? []).length, 8);
});

test("both give the same purposes", () => {
  for (const [, , type, notes] of table) {
    const named = [
      ["Analytics", /Analytics/],
      ["ThirdPartyAdvertising", /Third-Party Advertising/],
    ].filter(([, words]) => words.test(notes));
    // Unless noted, a type is there for the app to work.
    const expected = named.map(([purpose]) => purpose);
    if (!named.length || /App Functionality/.test(notes)) expected.push("AppFunctionality");
    assert.deepEqual(collected[KEYS[type]].purposes, expected.sort(), type);
  }
});

test("everything is linked to the account and nothing is used to track", () => {
  for (const [kind, { linked, tracking }] of Object.entries(collected)) assert.deepEqual([linked, tracking], [true, false], kind);
  assert.match(manifest, /<key>NSPrivacyTracking<\/key>\s*<false\/>/);
});

test("deal values and account pictures remain, media capture and payment methods are absent", () => {
  for (const key of ["OtherFinancialInfo", "PhotosorVideos", "CustomerSupport"]) {
    assert.deepEqual(collected[key].purposes, ["AppFunctionality"]);
  }
  for (const key of ["PaymentInfo", "AudioData", "EmailsOrTextMessages", "ProductInteraction",
    "PerformanceData", "OtherDiagnosticData"]) assert.equal(collected[key], undefined);
  assert.doesNotMatch(manifest, /PurposeAnalytics/);
  assert.doesNotMatch(read("ios/App/App/Info.plist"), /UsageDescription|UIBackgroundModes/);
});

test("the app has no tracking domains or required-reason API entries", () => {
  for (const key of ["NSPrivacyTrackingDomains", "NSPrivacyAccessedAPITypes"]) {
    assert.match(manifest, new RegExp(`<key>${key}</key>\\s*<array/>`));
  }
});
