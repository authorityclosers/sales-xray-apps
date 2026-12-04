// Owner order, 5 Dec 2026: a retired sister-product code name never returns to this repo.
// Fails if it appears in any tracked path, any text file, or the branch name. The name is
// spelled by code points so this script passes its own check. Devanagari words are unaffected.
import { execFileSync } from "node:child_process";
import { readFileSync } from "node:fs";

const RETIRED = String.fromCharCode(110, 101, 101, 116, 105);
const files = execFileSync("git", ["ls-files", "-z"], { encoding: "utf8" }).split("\0").filter(Boolean);
const bad = [];
for (const file of files) {
  if (file.toLowerCase().includes(RETIRED)) { bad.push(`path: ${file}`); continue; }
  let data;
  try { data = readFileSync(file); } catch { continue; }
  if (data.subarray(0, 8192).includes(0)) continue; // binary
  if (data.toString("latin1").toLowerCase().includes(RETIRED)) bad.push(`text: ${file}`);
}
for (const key of ["GITHUB_HEAD_REF", "GITHUB_REF_NAME"]) {
  const ref = process.env[key] || "";
  if (ref.toLowerCase().includes(RETIRED)) bad.push(`branch: ${ref}`);
}
if (bad.length) {
  console.error("Retired name found (use the Sales X-Ray feature name):\n" + bad.slice(0, 40).join("\n"));
  process.exit(1);
}
console.log(`Retired-name guard: ${files.length} tracked files clean.`);
