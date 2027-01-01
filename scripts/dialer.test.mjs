import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";

const script = name => readFileSync(new URL(
  "../apps/phone/android/app/src/dialer/assets/" + name + ".js", import.meta.url), "utf8");

test("the phone reports unsupported before and after a repeated page load", () => {
  const events = [];
  const window = {
    SXPhone: {postMessage: () => assert.fail("unexpected setup")},
    dispatchEvent: event => events.push(event.detail.event),
  };
  window.top = window;
  const page = vm.createContext({
    window, history: {}, location: {pathname: "/leads"}, addEventListener() {},
    CustomEvent: class { constructor(type, opts) { this.detail = opts.detail; } },
  });
  vm.runInContext(script("sx-phone"), page);
  const first = window.__sxPhone;
  vm.runInContext(script("sx-phone"), page);
  assert.equal(window.__sxPhone, first);
  for (const name of ["callLogHealth", "checkCallsNow", "chooseSim"]) {
    assert.deepEqual(JSON.parse(JSON.stringify(window.SXPhone[name]())), {
      v: 1, state: "unsupported", lastCheckedAt: null, lastLoggedAt: null, waiting: 0, sim: "single", sims: [],
    });
  }
  first.onNative("resume");
  assert.deepEqual(events, ["resume"]);
});

function emptyOutbox() {
  const request = {result: {objectStoreNames: {contains: () => false}, close() {}}};
  queueMicrotask(() => request.onsuccess());
  return request;
}

function database(open) {
  return {
    open: name => name === "sx-outbox" ? emptyOutbox() : open,
    deleteDatabase(name) {
      assert.equal(name, "sx-outbox");
      const request = {};
      queueMicrotask(() => request.onsuccess());
      return request;
    },
  };
}

test("cleanup waits for a durable mirror write and does not delete later edits", async () => {
  const old = [{url: "/v1/lead-desk/leads/id/calls/phone", body: "old duration"}, {url: "/v1/lead-desk/phone-log"}, {url: "/calls/phone/?retry=1"}];
  const edits = [{url: "/leads/id/dispose"}, {url: "/leads/id/notes"}];
  const rows = [...old, ...edits];
  const localStorage = {
    "sx.last-access": "workspace", "sx.capture:old": "suggestion", "sx-writes:v1": JSON.stringify(rows),
    "sx-after-call-pending": "lead", "sx-capture-setup:fixture": "old",
    getItem(k) { return this[k]; }, setItem(k,v) { this[k]=v; }, removeItem(k) { delete this[k]; },
  };
  let mirror = rows;
  const read = { result: rows };
  const tx = { objectStore: () => ({ get: () => read, put: value => { mirror = value; } }) };
  const open = { result: { transaction: () => tx, close() {} } };
  const indexedDB = database(open);
  const run = () => vm.runInNewContext(script("upgrade"), { localStorage, indexedDB });
  const pending = run();
  open.onsuccess();
  read.onsuccess();
  assert.equal(localStorage["sx.dialer.migrated.v2"], undefined);
  tx.oncomplete();
  await pending;
  assert.deepEqual(mirror, edits);
  assert.deepEqual(JSON.parse(localStorage["sx-writes:v1"]), edits);
  assert.equal(localStorage["sx.last-access"], "workspace");
  assert.equal(localStorage["sx-after-call-pending"], "lead");
  assert.equal(localStorage["sx.capture:old"], undefined);
  assert.equal(localStorage["sx-capture-setup:fixture"], undefined);
  localStorage["sx-writes:v1"] = JSON.stringify([{ url: old[0].url, body: "new seller entry" }]);
  await run();
  assert.match(localStorage["sx-writes:v1"], /new seller entry/);
});

test("logged calls survive both queues without measurements and retain their command and seller", async () => {
  const call = { id: "waiting", identity: "seller:company", lead: "lead", method: "POST",
    url: "/v1/lead-desk/leads/lead/calls/phone/?retry=1", state: "waiting", at: 101, nextAt: 102,
    body: JSON.stringify({ command_id: "waiting", duration_seconds: 47, tracked_started_at: "start" }) };
  const clean = { ...call, body: JSON.stringify({ command_id: "waiting", tracked_started_at: "start" }) };
  const note = { url: "/leads/lead/notes", body: "edit" };
  const bad = ["{", "[]", "null", '"text"', "1"].map(body => ({ ...call, body }));
  const other = { ...call, id: "other", identity: "other:company", body: '{"command_id":"other"}' };
  const rows = [call, ...bad, { ...call, url: "/v1/lead-desk/phone-log?retry=1" }, note];
  for (const source of ["both", "local", "mirror", "closed"]) {
    const mirrorOnly = source === "mirror" || source === "closed";
    const localStorage = {
      "sx-writes:v1": JSON.stringify(mirrorOnly ? [other] : rows),
      "sx-writes:v1:closed": source === "closed" ? '[["waiting", 102]]' : "[]",
      getItem(k) { return this[k]; }, setItem(k, v) { this[k] = v; }, removeItem(k) { delete this[k]; },
    };
    const read = { result: source === "local" ? [other] : structuredClone(rows) };
    const tx = { objectStore: () => ({ get: () => read, put: value => { read.result = value; } }) };
    const open = { result: { transaction: () => tx, close() {} } };
    for (let attempt = 0; attempt < 2; attempt++) {
      // Retry after interruption before the marker is durable.
      delete localStorage["sx.dialer.migrated.v2"];
      const pending = vm.runInNewContext(script("upgrade"), {
        localStorage, indexedDB: database(open),
      });
      open.onsuccess();
      read.onsuccess();
      tx.oncomplete();
      await pending;
      assert.deepEqual(JSON.parse(localStorage["sx-writes:v1"]), mirrorOnly ? [other] : [clean, note]);
      assert.deepEqual(read.result, source === "local" ? [other] : [clean, note]);
      assert.equal(localStorage["sx-writes:v1:closed"], source === "closed" ? '[["waiting", 102]]' : "[]");
    }
  }
});

test("an unreadable local queue cannot strand a valid mirror and other drafts", async () => {
  const localStorage = {
    "sx-writes:v1": "[", "sx-after-call-state:v1": "draft",
    getItem(k) { return this[k]; }, setItem(k, v) { this[k] = v; }, removeItem(k) { delete this[k]; },
  };
  const note = {url: "/notes"};
  const read = {result: [note, {url: "/calls/phone"}]};
  let mirror;
  const tx = {objectStore: () => ({get: () => read, put: rows => { mirror = rows; }})};
  const open = {result: {transaction: () => tx, close() {}}};
  const migrated = vm.runInNewContext(script("upgrade"), {localStorage, indexedDB: database(open)});
  open.onsuccess();
  read.onsuccess();
  tx.oncomplete();
  await migrated;
  assert.equal(localStorage["sx-writes:v1"], undefined);
  assert.equal(localStorage["sx-after-call-state:v1"], "draft");
  assert.deepEqual(mirror, [note]);
});

test("only an explicit main dispatch can sign the checked bundle after the journey", () => {
  const workflow = readFileSync(new URL("../.github/workflows/android-dialer.yml", import.meta.url), "utf8");
  assert.match(workflow, /sign_dialer:\s+description: [^\n]+\s+type: boolean\s+default: false/);
  const job = workflow.split("\n  sign-dialer:\n")[1];
  assert.match(job, /needs: bundle\s+if: github.event_name == 'workflow_dispatch' && github.ref == 'refs\/heads\/main' && inputs.sign_dialer && !inputs.web_ref\s+environment: android-release/);
  const steps = ["needs.bundle.outputs.digest", "sha256sum -c -", "jarsigner -keystore",
    "jarsigner -verify -strict", "check-play-bundle.sh signed/company-dialer.aab signed --no-call-log --signed",
    "actions/upload-artifact@"];
  let last = -1;
  for (const step of steps) {
    assert.ok(job.indexOf(step) > last, step);
    last = job.indexOf(step);
  }
  assert.doesNotMatch(job, /gradlew|play-upload|id-token:/);
});

test("failed saves cannot open the first page and a retry finishes before opening", async () => {
  for (const failure of ["local", "transaction", "put", "abort", "marker"]) {
    let fail = true;
    const old = [{url: "/calls/phone"}, {url: "/notes"}];
    const localStorage = {
      "sx-writes:v1": JSON.stringify(old),
      getItem(k) { return this[k]; },
      setItem(k,v) {
        if (fail && failure === "local") throw Error("storage full");
        if (!(fail && failure === "marker" && k.includes("migrated"))) this[k] = v;
      },
    };
    const read = { result: old };
    let mirror = old;
    const tx = { abort() { this.onabort(); }, objectStore: () => ({
      get: () => read, put(value) {
        if (fail && failure === "put") throw Error("storage full");
        if (!fail || failure !== "abort") mirror = value;
      },
    }) };
    const open = { result: { transaction() {
      if (fail && failure === "transaction") throw Error("unavailable");
      return tx;
    }, close() {} } };
    let opened = 0;
    async function boot() {
      const pending = vm.runInNewContext(script("upgrade"), {localStorage, indexedDB: database(open)});
      if (!fail || failure !== "local") {
        open.onsuccess();
        if (!fail || failure !== "transaction") {
          read.onsuccess();
          if (fail && failure === "abort") tx.abort();
          else if (!fail || failure !== "put") tx.oncomplete();
        }
      }
      await pending;
      opened++;
    }
    await assert.rejects(boot());
    assert.equal(opened, 0);
    assert.equal(localStorage["sx.dialer.migrated.v2"], undefined);
    fail = false;
    await boot();
    assert.deepEqual(mirror, [old[1]]);
    assert.equal(opened, 1);
  }
});

test("a reload creates a new phone address and subframes get no channel", () => {
  const sent = [];
  function load(id, top) {
    const window = { addEventListener(type, receive) {
      assert.equal(type, "message");
      this.attach = source => receive({source, data: "sx-phone-port", ports: [{postMessage: data => sent.push(data)}]});
    } };
    window.top = top ?? window;
    const page = { window, crypto: { randomUUID: () => id }, EventTarget };
    vm.runInNewContext(script("dialer-channel"), page);
    return window;
  }
  const first = load("first");
  const next = load("next");
  assert.equal(load("frame", next).SXPhone, undefined);
  first.SXPhone.postMessage("status");
  next.SXPhone.postMessage("status");
  first.attach(next);
  assert.deepEqual(sent, []);
  first.attach(null);
  next.attach(null);
  next.SXPhone.postMessage("theme");
  assert.deepEqual(sent, ["first:status", "next:status", "next:theme"]);
  assert.throws(() => { next.SXPhone.page = first.SXPhone.page; }, TypeError);
  assert.notEqual(next.SXPhone.page, first.SXPhone.page);
});

test("account closure removes only that seller across companies in both queues, including on retry", async () => {
  const rows = ["member:one", "member:two", "member2:one", "other:member"].map(identity => ({
    identity, url: "/notes", body: identity, state: "waiting",
  }));
  const localStorage = {
    "sx.dialer.migrated.v2": "1", "sx-writes:v1": JSON.stringify(rows),
    getItem(k) { return this[k]; }, setItem(k, v) { this[k] = v; },
  };
  const read = { result: [...rows, { identity: "another:one", body: "mirror only" }] };
  const kept = read.result.slice(2);
  let write;
  const tx = { objectStore: () => ({ get: () => read, put: rows => { write = rows; } }) };
  const open = { result: { transaction: () => tx, close() {} } };
  const run = closedPerson => vm.runInNewContext(script("upgrade"), {
    localStorage, indexedDB: database(open), closedPerson,
  });
  await run("");
  assert.equal(open.onsuccess, undefined);
  assert.deepEqual(JSON.parse(localStorage["sx-writes:v1"]), rows);
  for (const abort of [true, false]) {
    const pending = run("member");
    assert.deepEqual(JSON.parse(localStorage["sx-writes:v1"]), rows.slice(2));
    open.onsuccess();
    read.onsuccess();
    assert.deepEqual(write, kept);
    if (abort) {
      tx.onabort();
      await assert.rejects(pending);
      assert.equal(read.result.length, 5);
    } else {
      read.result = write;
      tx.oncomplete();
      await pending;
      assert.deepEqual(read.result, kept);
    }
  }
});

test("the next seller cannot resume an old attachment outbox, even after interruption", async () => {
  const localStorage = {
    "sx.dialer.migrated.v1": "1",
    getItem(k) { return this[k]; }, setItem(k, v) { this[k] = v; },
  };
  const outbox = [{ kind: "bug", body: { screenshot: "image-A", voice: "audio-A" } }];
  const sent = [];
  for (const event of ["onblocked", "onerror", "onsuccess"]) {
    const deletion = {};
    const tx = { objectStore: () => ({ get: () => ({}) }) };
    const open = { result: { transaction: () => tx, close() {} } };
    const indexedDB = { open: name => name === "sx-outbox" ? emptyOutbox() : open, deleteDatabase(name) {
      assert.equal(name, "sx-outbox");
      return deletion;
    } };
    const firstPage = vm.runInNewContext(script("upgrade"), { localStorage, indexedDB })
      .then(() => sent.push(...outbox.map(item => ({ seller: "B", item }))));
    if (open.onsuccess) { open.onsuccess(); tx.oncomplete(); }
    await new Promise(resolve => setImmediate(resolve));
    assert.deepEqual(sent, []);
    assert.equal(localStorage["sx.dialer.migrated.v2"], undefined);
    if (event === "onblocked") {
      deletion.onblocked?.();
      await new Promise(resolve => setImmediate(resolve));
      assert.equal(localStorage["sx.dialer.migrated.v2"], undefined);
      assert.deepEqual(sent, []);
      deletion.onerror();
    } else {
      if (event === "onsuccess") {
        deletion.onblocked?.();
        outbox.length = 0;
      }
      deletion[event]();
    }
    if (event !== "onsuccess") await assert.rejects(firstPage);
    else await firstPage;
  }
  assert.equal(localStorage["sx.dialer.migrated.v2"], "1");
  assert.deepEqual(sent, []);
});

test("the Gradle wrapper verifies the selected distribution", () => {
  const properties = readFileSync(new URL(
    "../apps/phone/android/gradle/wrapper/gradle-wrapper.properties", import.meta.url), "utf8");
  assert.match(properties, /^distributionUrl=.*\/gradle-8\.14\.3-all\.zip$/m);
  assert.match(properties, /^distributionSha256Sum=ed1a8d686605fd7c23bdf62c7fc7add1c5b23b2bbc3721e661934ef4a4911d7c$/m);
});

test("account cleanup records the seller before waiting at most five seconds for the mirror", async () => {
  const source = readFileSync(new URL("dialer-web.mjs", import.meta.url), "utf8");
  const body = source.match(/\x60( +forgetTyped\(\);[^\x60]+)\x60/)[1];
  const calls = [];
  let timer;
  const result = vm.runInNewContext("(async()=>{" + body.replace("<void>", "") + "})()", {
    person: "seller", forgetTyped() {}, forgetPerson() {}, writesMirrored: () => new Promise(() => {}),
    window: {setTimeout(fn, ms) { assert.equal(ms, 5000); timer = fn; }},
    accountClosed: async (id, ready = false) => calls.push([id, ready]),
  });
  assert.deepEqual(calls, [["seller", false]]);
  timer();
  await result;
  assert.deepEqual(calls, [["seller", false], ["seller", true]]);
});

function originStore(data = {}, mirror = [], reports = 0) {
  const localStorage = {...data, getItem(k) { return this[k] ?? null; },
    setItem(k,v) { this[k] = v; }, removeItem(k) { delete this[k]; }};
  const state = {localStorage, mirror, reports};
  function request(result) {
    const event = {result};
    queueMicrotask(() => event.onsuccess());
    return event;
  }
  const indexedDB = {
    open(name) {
      if (name === "sx-outbox") return request({
        objectStoreNames: {contains: k => k === "items"}, close() {},
        transaction() {
          const tx = {objectStore: () => ({count() {
            const result = {result: state.reports};
            queueMicrotask(() => result.onsuccess?.());
            state.counting = true;
            setImmediate(() => { state.counting = false; tx.oncomplete?.(); });
            return result;
          }})};
          return tx;
        },
      });
      if (state.denied) throw Object.assign(Error(), {name: state.denied});
      assert.equal(name, "sx-writes");
      return request({ close() {}, transaction(k, mode, opts) {
        assert.equal(k, "queue");
        assert.equal(opts.durability, "strict");
        let next = state.mirror;
        const tx = {abort() { this.onabort(); }, objectStore: () => ({
          get(name) {
            if (name === "imported") return {result: state.receipt};
            const read = request(structuredClone(state.mirror));
            queueMicrotask(() => {
              if (state.abort) tx.onabort();
              else { state.mirror = next; tx.oncomplete(); }
            });
            return read;
          },
          put(value, name) {
            assert.equal(mode, "readwrite");
            if (name === "imported") { if (!state.abort) state.receipt = structuredClone(value); }
            else next = structuredClone(value);
          },
          delete() { assert.equal(mode, "readwrite"); next = []; },
        })};
        return tx;
      }});
    },
    deleteDatabase(name) {
      assert.equal(name, "sx-outbox");
      if (state.counting) throw Error("delete blocked by active count transaction");
      if (state.reports) assert.ok(Number(localStorage["sx.dialer.notice"]) & 1);
      state.reports = 0;
      return request();
    },
  };
  state.run = (phase, previous = null, closedPerson = "") => vm.runInNewContext(script("upgrade"),
    {localStorage, indexedDB: state.missing ? undefined : indexedDB, phase, previous, closedPerson});
  return state;
}

test("move scoped edits between two origins only after strict confirmation, including interrupted retries", async () => {
  const row = (id, end, identity = "a:team") => ({id, identity, method: "POST", state: "waiting", at: 1, nextAt: 2,
    url: "/v1/lead-desk/leads/id/" + end, body: JSON.stringify({command_id: id, note: "</script>", duration_seconds: 42})});
  const call = row("call", "calls/phone");
  const key = "sx-writes:v1", closed = key + ":closed";
  const local = [call, row("unknown","notes","a:"), row("log","phone-log"), row("closed","notes")];
  const old = originStore({[key]: JSON.stringify(local), [closed]: '[["closed",7]]', "sx-draft:x":"old"},
    [call, row("note","notes"), row("later","follow-up","b:team"), row("already","dispose")], 2);
  const current = originStore({[key]: JSON.stringify([row("new","stage")]), [closed]: '[["already",5]]'});
  const payload = await old.run("read");
  assert.equal(payload.notice, 3);
  assert.equal(payload.clear, true);
  assert.equal(old.reports, 0);
  assert.equal(old.localStorage["sx-draft:x"], "old");
  assert.deepEqual(Array.from(payload.rows, r => r.id), ["call","note","later","already"]);
  assert.equal(JSON.parse(payload.rows[0].body).duration_seconds, undefined);
  const denied = originStore();
  denied.denied = "VersionError";
  assert.equal((await denied.run("install", payload)).deferred, true);
  assert.equal(denied.localStorage[key], undefined);
  assert.equal(old.mirror.length, 4);
  current.abort = true;
  await assert.rejects(current.run("install", payload));
  assert.equal(old.mirror.length, 4);
  assert.equal(old.localStorage[key], JSON.stringify(local));
  current.abort = false;
  for (let i = 0; i < 2; i++) {
    assert.equal((await current.run("install", await old.run("read"))).committed, true);
    assert.deepEqual(current.mirror.map(r => r.id), ["new","call","note","later"]);
    assert.deepEqual(JSON.parse(current.localStorage[key]), current.mirror);
    assert.deepEqual(JSON.parse(current.localStorage[closed]), [["already",5],["closed",7]]);
  }
  old.abort = true;
  await assert.rejects(old.run("clear"));
  assert.equal(old.mirror.length, 4);
  old.abort = false;
  await old.run("clear");
  assert.equal(old.localStorage[key], undefined);
  assert.deepEqual(old.mirror, []);
});

test("unmarked drafts stay out of both seller orders and an old chat triggers only a notice", async () => {
  for (const first of ["a","b"]) {
    const store = originStore({"sx-draft:lead":"note","sx.chats.out:one":"pending","sx.last-access":first}, [], 1);
    assert.equal((await store.run("install")).notice, 7);
    for (const who of [first, first === "a" ? "b" : "a"]) {
      store.localStorage["sx:typed-by"] = who;
      await store.run("install");
      assert.equal(store.localStorage["sx-draft:lead"], undefined);
      assert.equal(store.localStorage["sx.dialer.locked:sx-draft:lead"], "note");
      assert.equal(store.localStorage["sx.chats.out:one"], "pending");
    }
    const marked = originStore({"sx:typed-by":first,"sx-draft:lead":"mine"});
    assert.equal((await marked.run("install")).notice, 0);
    assert.equal(marked.localStorage["sx-draft:lead"], "mine");
  }
});

test("an inaccessible mirror stays isolated while local cleanup and closure can finish", async () => {
  for (const denial of ["missing","SecurityError","VersionError","NotFoundError","InvalidStateError"]) {
    const store = originStore({"sx-writes:v1":JSON.stringify([{url:"/phone-log"},{identity:"a:team"},{identity:"b:team"}])});
    store.denied = denial;
    store.missing = denial === "missing";
    assert.equal((await store.run("install")).committed, false);
    assert.equal(store.localStorage["sx.dialer.mirror-off"], "1");
    await store.run("install", null, "a");
    assert.deepEqual(JSON.parse(store.localStorage["sx-writes:v1"]), [{identity:"b:team"}]);
    assert.equal(store.localStorage["sx.dialer.migrated.v2"], "1");
  }
});

test("a restart after sending but before retirement imports neither command twice", async () => {
  const key = "sx-writes:v1";
  const edits = ["notes", "calls/phone"].map(id => ({id, identity:"a:team", method:"POST",
    url:"/v1/lead-desk/leads/lead/" + id, body:JSON.stringify({command_id:id})}));
  const old = originStore({[key]:JSON.stringify(edits)}, edits);
  const current = originStore({[key]:JSON.stringify([edits[0]])});
  const sent = [];
  for (let attempt = 0; attempt < 3; attempt++) {
    await current.run("install", await old.run("read"));
    sent.push(...current.mirror.map(row => row.id));
    current.mirror = [];
    delete current.localStorage[key];
    delete current.localStorage[key + ":closed"];
  }
  assert.deepEqual(sent, ["notes", "calls/phone"]);
  await old.run("clear");
  assert.equal(old.localStorage[key], undefined);
});

test("corrupt queue sources stay available for a later cold start", async () => {
  const key = "sx-writes:v1";
  const source = originStore({[key]:"["});
  await assert.rejects(source.run("read"));
  assert.equal(source.localStorage[key], "[");
  const badMirror = originStore({}, "broken");
  await assert.rejects(badMirror.run("read"));
  assert.equal(badMirror.mirror, "broken");
});

test("an expired document cannot alter either address or clear a source", async () => {
  for (const phase of ["read","install","clear"]) {
    const key = "sx-writes:v1";
    const localStorage = originStore({[key]:"[1]"}).localStorage;
    await assert.rejects(vm.runInNewContext(script("upgrade"), {localStorage, phase, expiresAt: 1}), /deferred/);
    assert.equal(localStorage[key], "[1]");
  }
});

test("empty addresses open without creating databases and a completed install stays fast", async () => {
  const localStorage = originStore().localStorage;
  const indexedDB = {databases: async () => [], open: () => assert.fail("unexpected database")};
  const run = phase => vm.runInNewContext(script("upgrade"), {localStorage, indexedDB, phase});
  assert.equal((await run("read")).clear, false);
  assert.equal((await run("install")).committed, true);
  assert.equal((await run("install")).committed, true);
});
