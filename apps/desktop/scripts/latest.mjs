// Writes latest-darwin.json and latest-windows.json, which the installed app asks for new versions of itself
// (plugins.updater in src-tauri/tauri.conf.json). One list for each system, so that a run which built only one of them
// says nothing about the other.
// Run: node scripts/latest.mjs <folder> <version> <owner/repo> <tag>
import { readdirSync, readFileSync, writeFileSync } from "node:fs";
import path from "node:path";
import { pathToFileURL } from "node:url";

const KINDS = [
  { system: "darwin", file: /^Sales XRay\.app\.tar\.gz$/, keys: ["darwin-aarch64", "darwin-x86_64"] },
  { system: "windows", file: /^Sales XRay_[\d.]+_x64-setup\.exe$/, keys: ["windows-x86_64", "windows-x86_64-nsis", "windows-x86_64-msi"] },
];

/** `read(name)`: the text of a file. A system without a signed update gets no list. */
export function lists(names, read, { version, repository, tag, at }) {
  return KINDS.flatMap(({ system, file, keys }) => {
    const update = names.find((name) => file.test(name) && names.includes(`${name}.sig`));
    if (!update) return [];
    // GitHub puts a dot where a file's name has a space.
    const url = `https://github.com/${repository}/releases/download/${tag}/${encodeURIComponent(update.replaceAll(" ", "."))}`;
    const signature = read(`${update}.sig`).trim();
    if (!signature) throw new Error(`${update}.sig is empty`);
    return [{ name: `latest-${system}.json`, list: { version, pub_date: at, platforms: Object.fromEntries(keys.map((key) => [key, { signature, url }])) } }];
  });
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [folder, version, repository, tag] = process.argv.slice(2);
  const written = lists(readdirSync(folder), (name) => readFileSync(path.join(folder, name), "utf8"), { version, repository, tag, at: new Date().toISOString() });
  for (const { name, list } of written) writeFileSync(path.join(folder, name), `${JSON.stringify(list, null, 2)}\n`);
  console.log(written.length ? `Update lists: ${written.map(({ name }) => name).join(", ")}` : "No signed updates in this run: no update list.");
}
