// The settings files agree with the code, so nothing can be opened to a site by accident.
import assert from "node:assert/strict";
import { existsSync, readFileSync, readdirSync } from "node:fs";
import test from "node:test";

const at = (file) => new URL(`../${file}`, import.meta.url);
const read = (file) => readFileSync(at(file), "utf8");
const json = (file) => JSON.parse(read(file));
const live = json("src-tauri/tauri.conf.json");
const dev = json("src-tauri/tauri.dev.conf.json");
/** Not a word of this app: a page on a Mac needs it for its own "Print". */
const PRINT = "core:webview:allow-print";
const words = (file) => json(`src-tauri/capabilities/${file}.json`).permissions.filter((name) => name !== PRINT).map((name) => name.replace(/^allow-/, ""));
const source = readdirSync(at("src-tauri/src")).map((file) => read(`src-tauri/src/${file}`)).join("\n");

test("the site may say four words, and no other address may say one", () => {
  for (const [file, address] of [["page", live.app.windows[0].url], ["page-dev", dev.app.windows[0].url]]) {
    const page = json(`src-tauri/capabilities/${file}.json`);
    assert.deepEqual(page.permissions, ["allow-state", "allow-notice", "allow-browser", "allow-about", PRINT]);
    assert.deepEqual(page.remote.urls, [`${address}*`]);
    assert.deepEqual(page.windows, ["main"]);
    assert.equal(page.local, false);
  }
});

test("the words of the app's own pages are never opened to a site", () => {
  const own = json("src-tauri/capabilities/own.json");
  assert.equal(own.remote, undefined);
  assert.equal(words("own").some((word) => words("page").includes(word)), false);
});

test("each app carries its own site's list, and never the other's", () => {
  assert.deepEqual(live.app.security.capabilities, ["page", "own"]);
  assert.deepEqual(dev.app.security.capabilities, ["page-dev", "own"]);
});

test("every command is in the list, in the handler and in a permission", () => {
  const listed = [...read("src-tauri/build.rs").split("= &[")[1].split("];")[0].matchAll(/"([a-z]+)"/g)].map((m) => m[1]);
  const handled = [...source.split("generate_handler![")[1].split("]")[0].matchAll(/::([a-z]+)/g)].map((m) => m[1]);
  const written = [...source.matchAll(/#\[tauri::command\]\s*pub fn ([a-z]+)/g)].map((m) => m[1]);
  for (const list of [handled, written, [...words("page"), ...words("own")]]) assert.deepEqual([...list].sort(), [...listed].sort());
});

test("the bundled pages load nothing from elsewhere and have no script in them", () => {
  assert.match(live.app.security.csp, /default-src 'none'/);
  assert.doesNotMatch(live.app.security.csp, /unsafe|https:|\*/);
  for (const page of ["index.html", "browser.html", "panel.html"]) {
    const html = read(`www/${page}`);
    assert.doesNotMatch(html, /<script(?![^>]* src="[a-z]+\.js")|style="| on[a-z]+="|https?:/, page);
    for (const [, file] of html.matchAll(/(?:src|href)="([^"]+)"/g)) assert.ok(existsSync(at(`www/${file}`)), file);
  }
});

test("the bundled pages ask only for words the app knows", () => {
  const said = [...read("www/panel.js").matchAll(/say\("([a-z]+)"/g), ...(read("www/index.html") + read("www/browser.html")).matchAll(/data-say="([a-z]+)"/g)].map((m) => m[1]);
  assert.ok(said.length > 6);
  for (const word of said) assert.ok(words("own").includes(word), word);
});

test("the panel's page and its window know the same greatest height", () => {
  const most = /height\.clamp\(80\.0, (\d+)\.0\)/.exec(read("src-tauri/src/panel.rs"))[1];
  assert.ok(read("www/app.css").includes(`max-height: ${most}px`));
  assert.ok(read("www/panel.js").includes(`Math.min(${most}, screen.availHeight - 16)`));
});

test("updates come only from this repository, signed and for the very version", () => {
  const { updater } = live.plugins;
  assert.deepEqual(updater.endpoints, ["https://github.com/authorityclosers/sales-xray-apps/releases/download/sales-xray-desktop-latest/latest-{{target}}.json"]);
  assert.equal(updater.requireSignedVersion, true);
  // The key comes in with the build that is published. Without one the app never asks for a new version.
  assert.equal(updater.pubkey, "");
  assert.equal(dev.plugins, undefined);
});

test("the way back from the browser is the address the server sends people to", () => {
  const scheme = /SCHEME: &str = "([^"]+)"/.exec(read("core/src/sign_in.rs"))[1];
  assert.equal(scheme, "com.authorityclosers.salesxray");
  assert.deepEqual(live.plugins["deep-link"].desktop.schemes, [scheme]);
  assert.ok(read("msix/AppxManifest.xml").includes(`<uap:Protocol Name="${scheme}"`));
});

test("the window is made by the app, at a size a small screen has", () => {
  for (const { app } of [live, dev]) {
    const [window] = app.windows;
    assert.equal(window.create, false);
    assert.ok(window.minWidth <= 480 && window.minHeight <= 600);
  }
});

test("the build that is only tried has a made-up page on the same computer, and the site's four words", () => {
  const check = json("check/tauri.check.conf.json");
  assert.equal(new URL(check.app.windows[0].url).hostname, "localhost");
  assert.equal(check.app.security.capabilities[0], "own");
  const page = check.app.security.capabilities[1];
  assert.deepEqual(page.permissions, json("src-tauri/capabilities/page.json").permissions);
  assert.deepEqual(page.remote.urls, [`${check.app.windows[0].url}*`]);
  assert.notEqual(check.identifier, live.identifier);
});
