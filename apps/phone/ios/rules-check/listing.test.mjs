import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const document = readFileSync(new URL("../../APP-STORE.md", import.meta.url), "utf8");
const listing = document.split("## Listing (")[1].split("## App Privacy")[0];
const [promo, description, update] = [...listing.matchAll(/```\n([\s\S]+?)\n```/g)].map(match => match[1]);

test("company access and seller actions in the iPhone listing", () => {
  assert.match(description, /company invited/);
  assert.match(description, /log a call yourself/);
  assert.match(description, /follow.up/i);
  assert.doesNotMatch(listing, /sign[ -]?up|create (?:your|an) account|automatic|call history|call log access|trial|upgrade|sales coach/i);
});

test("the listing fits the text fields", () => {
  for (const [, limit, value] of listing.matchAll(/\| [^|]+? \((\d+)\) \| ([^|]+) \|/g)) {
    assert.ok(value.replaceAll("`", "").length <= Number(limit));
  }
  for (const [value, limit] of [[promo, 170], [description, 4000], [update, 4000]]) {
    assert.ok(value && value.length <= limit);
  }
});
