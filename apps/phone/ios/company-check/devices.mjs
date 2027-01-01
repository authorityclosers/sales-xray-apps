import { readFileSync } from "node:fs";
import { portraitRuntimes } from "../simulator-runtimes.mjs";

const { devices } = JSON.parse(readFileSync(0, "utf8"));
const all = portraitRuntimes(devices);
if (!all.length) throw Error("No installed iPhone runtime");
for (const runtime of new Set([all[0], all.at(-1)])) {
  const phones = devices[runtime].filter(d => d.isAvailable && /^iPhone /.test(d.name));
  const picked = new Set();
  for (const [size, patterns] of [
    ["largest", [/16 Pro Max$/, /Pro Max$/, /Plus$/]],
    ["small", [/SE /, /mini$/, /16e$/, /17e$/, /iPhone 1[2345]$/, /iPhone \d+$/]],
    ["normal", [/16 Pro$/, /Pro$/, /iPhone \d+$/, /Air/]],
  ]) {
    const phone = patterns.map(pattern => phones.find(d => !picked.has(d.udid) && pattern.test(d.name))).find(Boolean);
    if (!phone) throw Error("Missing " + size + " phone on " + runtime);
    picked.add(phone.udid);
    console.log(phone.udid, runtime.split(".").at(-1) + "-" + size + "-" + phone.name.replaceAll(" ", "-"));
  }
}
