// bridge.js as it runs before the site's page: which pages get the four words, and what they can do with them.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

const SITE = "https://app.salesxray.in";
const code = readFileSync(new URL("../src-tauri/bridge.js", import.meta.url), "utf8").replace("__SITE__", SITE);

function page({ origin = SITE, frame = false, path = "/" } = {}) {
  const calls = [];
  const moves = [];
  const buttons = [];
  const target = new EventTarget();
  const window = {
    __TAURI_INTERNALS__: { invoke: (word, args) => (calls.push([word, args]), Promise.resolve(true)) },
    dispatchEvent: (event) => target.dispatchEvent(event),
    addEventListener: (name, listener) => target.addEventListener(name, listener),
    open: (url) => (moves.push(["window", url]), {}),
  };
  window.top = frame ? {} : window;
  const at = new URL(path, origin);
  const location = { origin, href: at.href, pathname: at.pathname, search: at.search, assign: (to) => moves.push(["assign", to]), reload: () => moves.push(["reload"]) };
  new Function("window", "location", "document", code)(window, location, { querySelectorAll: () => buttons });
  return { window, calls, moves, buttons, hears: (word, value) => window.__sxComputerHears(word, value) };
}

test("only the site's own page gets the words, and just these four", () => {
  assert.deepEqual(Object.keys(page().window.SXComputer), ["state", "notice", "signIn", "about"]);
  assert.ok(Object.isFrozen(page().window.SXComputer));
  for (const other of [{ origin: "https://example.com" }, { origin: "https://app.salesxray.in.example.com" }, { origin: "http://app.salesxray.in" }, { frame: true }]) {
    const { window } = page(other);
    assert.equal(window.SXComputer, undefined);
    assert.equal(window.__sxComputerHears, undefined);
  }
});

test("each word goes to the app as one named command", async () => {
  const { window, calls } = page();
  await window.SXComputer.state({ signedIn: false });
  await window.SXComputer.notice({ key: "a" });
  await window.SXComputer.signIn("https://accounts.google.com/");
  await window.SXComputer.about();
  assert.deepEqual(calls, [["state", { now: { signedIn: false } }], ["notice", { notice: { key: "a" } }], ["browser", { url: "https://accounts.google.com/" }], ["about", undefined]]);
});

test("a place opens in the page when it listens, and the plain way when it doesn't", () => {
  const deaf = page();
  deaf.hears("open", "/chats#chat=whatsapp:1");
  assert.deepEqual(deaf.moves, [["assign", `${SITE}/chats#chat=whatsapp:1`]]);
  const listens = page();
  let heard;
  listens.window.addEventListener("sx-computer", (event) => {
    heard = event.detail;
    event.preventDefault();
  });
  listens.hears("open", "/chats#chat=whatsapp:1");
  assert.deepEqual(heard, { open: "/chats#chat=whatsapp:1" });
  assert.deepEqual(listens.moves, []);
});

test("no place leads to another site", () => {
  const { moves, hears } = page();
  for (const place of ["//example.com", "https://example.com/", "javascript:alert(1)"]) hears("open", place);
  assert.deepEqual(moves, []);
});

test("what a Connect brings back is read anew on the page that is open already", () => {
  const same = page({ path: "/leads?tab=sources" });
  same.hears("load", "/leads?tab=sources#connect=google&handoff=x");
  assert.deepEqual(same.moves, [["assign", `${SITE}/leads?tab=sources#connect=google&handoff=x`], ["reload"]]);
  const other = page({ path: "/chats" });
  other.hears("load", "/leads?tab=sources#connect=google&handoff=x");
  assert.equal(other.moves.length, 1);
});

test("search works on a page from before the app too, by its own button that is on screen", () => {
  const { buttons, hears } = page();
  const pressed = [];
  const button = (name, seen) => ({ getClientRects: () => (seen ? [1] : []), click: () => pressed.push(name) });
  buttons.push(button("phone", false), button("computer", true));
  hears("search", null);
  assert.deepEqual(pressed, ["computer"]);
});

test("an unknown word does nothing", () => {
  const { moves, calls, hears } = page();
  for (const word of ["constructor", "toString", "run"]) hears(word, "x");
  assert.deepEqual([moves, calls], [[], []]);
});

test("an empty window is refused at once, a link's own window is asked for", () => {
  const { window, moves } = page();
  assert.equal(window.open("about:blank", "sales-xray-sign-in"), null);
  assert.equal(window.open(), null);
  assert.ok(window.open("https://example.com/"));
  assert.deepEqual(moves, [["window", "https://example.com/"]]);
});
