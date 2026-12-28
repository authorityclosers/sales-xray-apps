// payment.js as it runs in every frame: only a payment's own frame names its second window.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const read = (file) => readFileSync(new URL(`../${file}`, import.meta.url), "utf8");
const sites = [...read("core/src/links.rs").split("const PAYS")[1].split(";")[1].matchAll(/"([^"]+)"/g)].map((m) => m[1]);
const code = read("src-tauri/payment.js").replace("__PAYS__", JSON.stringify(sites));

function frame(origin, top = false) {
  const opened = [];
  const window = { open: (...all) => (opened.push(all), {}) };
  window.top = top ? window : {};
  new Function("window", "location", code)(window, { origin });
  return { window, opened };
}

test("a payment's empty second window comes with the name the app knows", () => {
  const name = /PAYMENT: &str = "([^"]+)"/.exec(read("core/src/links.rs"))[1];
  assert.equal(sites.length, 2);
  for (const site of sites) {
    const { window, opened } = frame(site);
    window.open("", "popup_1", "width=900");
    window.open("about:blank");
    window.open("https://bank.example/pay", "popup_2");
    assert.deepEqual(opened, [[name, "popup_1", "width=900"], [name], ["https://bank.example/pay", "popup_2"]]);
  }
});

test("no other frame and no page of its own gets it", () => {
  for (const [origin, top] of [["https://docs.google.com", false], ["https://api.razorpay.com.example.com", false], ["https://api.razorpay.com", true]]) {
    const { window, opened } = frame(origin, top);
    window.open("", "x");
    assert.deepEqual(opened, [["", "x"]]);
  }
});
