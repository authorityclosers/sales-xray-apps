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

test("the Gradle wrapper verifies the selected distribution", () => {
  const properties = readFileSync(new URL(
    "../apps/phone/android/gradle/wrapper/gradle-wrapper.properties", import.meta.url), "utf8");
  assert.match(properties, /^distributionUrl=.*\/gradle-8\.14\.3-all\.zip$/m);
  assert.match(properties, /^distributionSha256Sum=ed1a8d686605fd7c23bdf62c7fc7add1c5b23b2bbc3721e661934ef4a4911d7c$/m);
});

test("account cleanup records the seller before waiting at most five seconds for the mirror", async () => {
  const source = readFileSync(new URL("dialer-web.mjs", import.meta.url), "utf8");
  const body = source.match(/\x60( +const marked = accountClosed[^\x60]+)\x60/)[1];
  const calls = [];
  let timer;
  const result = vm.runInNewContext("(async()=>{" + body.replace("<void>", "") + "})()", {
    person: "seller", leaveIPhone() {}, forgetTyped() {}, forgetPerson() {}, writesMirrored: () => new Promise(() => {}),
    window: {setTimeout(fn, ms) { assert.equal(ms, 5000); timer = fn; }},
    accountClosed: async (id, ready = false) => calls.push([id, ready]),
  });
  assert.deepEqual(calls, [["seller", false]]);
  timer();
  await result;
  assert.deepEqual(calls, [["seller", false], ["seller", true]]);
});

// The two origins never share a storage object. Within each, distinguish
// the older mirror from the company's queue and commit the two puts together.
const legacy = "sx-writes:v1", fresh = "sx-company-writes:v1";
const row = (id, end = "notes", identity = "a:team") => ({id, identity, method:"POST",
  state:"waiting", at:1, nextAt:2, attempts:0, status:null, label:"Entry", lead:"lead",
  url:"/v1/lead-desk/leads/lead/" + end,
  body:JSON.stringify({command_id:id, ...(end.startsWith("calls/phone") ? {duration_seconds:47} : {note:"</script>"})})});
function originStore(data = {}, mirror = [], reports = 0) {
  const localStorage = {...data, getItem(k) { return this[k] ?? null; },
    setItem(k,v) { if (state.full) throw Error("full"); this[k]=v; },
    removeItem(k) { if (state.full) throw Error("full"); delete this[k]; }};
  const state = {localStorage, mirror, reports, live:[], receipt:[]};
  const indexedDB = {
    databases: async () => ["sx-writes", "sx-outbox", "sx-company-writes"].map(name => ({name})),
    open(name) {
      if (state.denied === name) throw Error("denied");
      const live = name === "sx-company-writes";
      const open = {result: {close() {}, objectStoreNames:{contains: () => true}, transaction(k, mode, opts) {
        assert.equal(opts.durability, "strict");
        const changes = {};
        const tx = {abort() { this.aborted = true; this.onabort(); }, objectStore: () => ({
          count() {
            state.counting = true;
            const read = {result:state.reports};
            queueMicrotask(() => read.onsuccess());
            setImmediate(() => { state.counting=false; tx.oncomplete(); });
            return read;
          },
          get(key) {
            if (key === "imported") return {result:structuredClone(state.receipt)};
            if (key === "closed") return {result:structuredClone(state.closed)};
            const read = {result:structuredClone(live ? state.live : state.mirror)};
            queueMicrotask(() => {
              read.onsuccess();
              if (tx.aborted) return;
              if (state.abort === name) return tx.abort();
              Object.assign(state, changes);
              tx.oncomplete();
            });
            return read;
          },
          put(value, key) {
            assert.equal(mode,"readwrite");
            if (state.refuse === key) throw Error("write");
            changes[key === "imported" ? "receipt" : live ? "live" : "mirror"] = structuredClone(value);
          },
        })};
        return tx;
      }}};
      queueMicrotask(() => open.onsuccess());
      return open;
    },
    deleteDatabase(name) {
      assert.equal(state.counting, false);
      if (state.blocked) return {};
      if (state.refused) throw Error("delete");
      if (name === "sx-outbox") state.reports = 0;
      else { assert.equal(name, "sx-writes"); state.mirror=[]; }
      return {};
    },
  };
  state.run = (phase, previous = {rows:[], discarded:[]}, closedPerson = "", retire = false) =>
    vm.runInNewContext(script("upgrade"), {localStorage, indexedDB: state.missing ? undefined : indexedDB,
      URL, phase, previous, closedPerson, retire, expiresAt:Date.now()+10000});
  return state;
}

test("read both addresses without mutation, confirm queue and receipts together, retire only on a later start", async () => {
  const call = row("call","calls/phone/?retry=1");
  const local = [call,row("log","phone-log"),row("bad","notes","a:"),row("closed")];
  const old = originStore({[legacy]:JSON.stringify(local), [legacy+":closed"]:'[["closed",7]]',
    "sx-draft:x":"old","sx.last-access":"workspace"},[call,row("note"),row("later","follow-up","b:team"),row("done")],2);
  const current = originStore({[legacy]:JSON.stringify([row("new","stage")]), [legacy+":closed"]:'[["done",5]]'});
  const payload = await old.run("read");
  assert.equal(payload.notice,3);
  assert.equal(old.reports,2);
  assert.equal(old.localStorage["sx-draft:x"],"old");
  assert.equal(old.localStorage["sx.last-access"],"workspace");
  for (const [kind,value] of [["denied","sx-company-writes"],["abort","sx-company-writes"],["refuse","imported"],["refuse","list"]]) {
    current[kind]=value;
    await assert.rejects(current.run("install",payload));
    assert.deepEqual(current.live,[]);
    assert.deepEqual(current.receipt,[]);
    assert.equal(old.reports,2);
    assert.equal(old.mirror.length,4);
    assert.equal(old.localStorage[legacy],JSON.stringify(local));
    delete current[kind];
  }
  for (let i=0;i<2;i++) {
    const result = await current.run("install",await old.run("read"));
    assert.equal(result.committed,true);
    assert.equal(result.notice,8);
    assert.deepEqual(current.live.map(r => r.id),["new","call","note","later"]);
    assert.deepEqual(current.receipt,current.live.map(r => r.id));
    assert.deepEqual(JSON.parse(current.localStorage[fresh]),current.live);
    assert.deepEqual(JSON.parse(current.live[1].body),{command_id:"call"});
    assert.equal(old.reports,2);
  }
  for (const fault of ["blocked","refused"]) {
    old[fault]=true;
    await old.run("read",undefined,"",true);
    assert.equal(old.reports,2);
    assert.equal(old.mirror.length,4);
    delete old[fault];
  }
  await old.run("read",undefined,"",true);
  assert.equal(old.localStorage[legacy],undefined);
  assert.deepEqual(old.mirror,[]);
  assert.equal(old.reports,0);
});

test("logged calls retain the command and owner, malformed bodies and automatic rows never enter either copy", async () => {
  const call = row("call","calls/phone");
  for (const source of ["local","mirror"]) {
    const rows=[call,{...call,id:"bad",body:"["},row("auto","%70hone-log"),{...call,id:"different"}];
    const store = originStore({[legacy]:JSON.stringify(source === "local" ? rows : [])},source === "mirror" ? rows : []);
    await store.run("install");
    assert.deepEqual(store.live,[{...call,body:'{"command_id":"call"}'}]);
    assert.deepEqual(JSON.parse(store.localStorage[fresh]),store.live);
  }
});

test("a damaged local copy or mirror never displaces a good note at either address", async () => {
  for (const bad of ["id","identity","method","url","body","at","nextAt","state"]) {
    const good=row("n"), damaged={...good,[bad]:null};
    for (const same of [true,false]) {
      const old=originStore({[legacy]:JSON.stringify([damaged])},same ? [good] : [damaged]);
      const now=originStore({[legacy]:JSON.stringify([damaged])},same ? [] : [good]);
      await now.run("install",await old.run("read"));
      assert.deepEqual(now.live,[good]);
    }
  }
});

test("two owners or different contents behind the same ID are counted once and neither is imported", async () => {
  for (const conflict of [row("id","notes","b:team"), {...row("id"),body:'{"command_id":"id","note":"other"}'}]) {
    const old=originStore({},[row("id"),row("id")]);
    const now=originStore({},[conflict,row("id")]);
    const result=await now.run("install",await old.run("read"));
    assert.equal(result.conflicts,1);
    assert.equal(result.notice,8);
    assert.deepEqual(now.live,[]);
    assert.deepEqual(now.receipt,[]);
  }
});

test("previous drafts stay hidden regardless of the old marker and task suggestions are not unfinished work", async () => {
  for (const first of ["a","b"]) {
    const store=originStore({"sx:task-titles":"sent"});
    assert.equal((await store.run("install")).notice,0);
    Object.assign(store.localStorage,{"sx-draft:lead":"note","sx.chats.out:one":"pending","sx.last-access":first});
    for (const seller of ["",first,first === "a" ? "b" : "a"]) {
      store.localStorage["sx:typed-by"]=seller;
      assert.equal((await store.run("install")).notice,6);
      assert.equal(store.localStorage["sx-draft:lead"],"note");
      assert.equal(store.localStorage["sx.chats.out:one"],"pending");
    }
    store.reports=1;
    assert.equal((await store.run("install")).notice,7);
  }
});

test("each unavailable database is retried on the next start with its contents intact", async () => {
  for (const name of ["missing","sx-writes","sx-outbox","sx-company-writes"]) {
    const store=originStore({},[row("mirror")],1);
    store.denied=name;
    store.missing=name==="missing";
    await assert.rejects(store.run("install"));
    assert.equal(store.localStorage["sx.dialer.mirror-off"],undefined);
    assert.deepEqual(store.mirror,[row("mirror")]);
    assert.equal(store.reports,1);
    store.denied=null;
    store.missing=false;
    await store.run("install");
    assert.deepEqual(store.live,[row("mirror")]);
  }
});

test("recovery after sending and before source retirement never reimports a command", async () => {
  const edits=[row("note"),row("call","calls/phone")];
  const old=originStore({[legacy]:JSON.stringify(edits)},edits);
  const now=originStore({},[edits[0]]);
  now.full=true;
  await assert.rejects(now.run("install",await old.run("read")));
  assert.deepEqual(now.receipt,["note","call"]);
  now.full=false;
  const sent=[];
  for(let attempt=0;attempt<3;attempt++) {
    await now.run("install",await old.run("read"));
    sent.push(...now.live.map(r=>r.id));
    now.live=[];
    delete now.localStorage[fresh];
    delete now.localStorage[fresh+":closed"];
  }
  assert.deepEqual(sent,["note","call"]);
  assert.deepEqual(old.mirror,edits);
});

test("malformed sources are retained, their intact copies still recover", async () => {
  for (const damaged of ["local","mirror"]) {
    const store=originStore({[legacy]:damaged==="local" ? "[" : JSON.stringify([row("n")])},damaged==="mirror" ? "bad" : [row("n")]);
    const result=await store.run("install");
    assert.equal(result.deferred,true);
    assert.deepEqual(store.live,[row("n")]);
    if (damaged==="local") assert.equal(store.localStorage[legacy],"[");
    else assert.equal(store.mirror,"bad");
  }
});

test("account cleanup survives interruption, keeps several closed sellers and preserves the other company", async () => {
  const kept=row("b","notes","ab:team");
  const rows=[row("a"),row("also","notes","a:two"),row("c","notes","c:team"),kept];
  const data={[legacy]:JSON.stringify(rows),"sx.chats.out:x":'{"who":"a:team"}',"sx-draft:x":"locked",
    "sx-after-call-pending":'{"account":"team:a"}',"sx-company:a:team:picks":"a","sx-company:ab:team:picks":"b"};
  const old=originStore(data,rows);
  const current=originStore({...data,[fresh]:JSON.stringify(rows),"sx-company-close:a":"1"},rows);
  current.live=structuredClone(rows);
  assert.deepEqual(Array.from((await current.run("install")).retry),["a"]);
  old.denied="sx-writes";
  await assert.rejects(old.run("read",undefined,"a,c"));
  old.denied=null;
  current.abort="sx-company-writes";
  await assert.rejects(current.run("install",await old.run("read",undefined,"a,c"),"a,c"));
  assert.equal(current.localStorage["sx-company-close:a"],"1");
  current.abort=null;
  await current.run("install",await old.run("read",undefined,"a,c"),"a,c");
  for(const store of [old,current]) {
    assert.deepEqual(store.mirror,[kept]);
    assert.deepEqual(JSON.parse(store.localStorage[legacy]),[kept]);
    assert.equal(store.localStorage["sx-draft:x"],"locked");
    assert.equal(store.localStorage["sx.chats.out:x"],undefined);
    assert.equal(store.localStorage["sx-after-call-pending"],undefined);
    assert.equal(store.localStorage["sx-company:a:team:picks"],undefined);
    assert.equal(store.localStorage["sx-company:ab:team:picks"],"b");
  }
  assert.equal(current.localStorage["sx-company-close:a"],undefined);
  assert.deepEqual(current.live,[kept]);
  assert.deepEqual(JSON.parse(current.localStorage[fresh]),[kept]);
});

test("an expired document cannot change either address or retire a source", async () => {
  for (const phase of ["read","install"]) for (const retire of [true,false]) {
    const localStorage=originStore({[legacy]:"[1]"}).localStorage;
    await assert.rejects(vm.runInNewContext(script("upgrade"),{localStorage,phase,retire,expiresAt:1}),/deferred/);
    assert.equal(localStorage[legacy],"[1]");
  }
});

test("empty addresses open without creating databases", async () => {
  const localStorage=originStore().localStorage;
  const indexedDB={databases:async()=>[],open:()=>assert.fail("unexpected database")};
  let previous;
  for(const phase of ["read","install"]) {
    previous=await vm.runInNewContext(script("upgrade"),{localStorage,indexedDB,phase,previous,
      expiresAt:Date.now()+10000,retire:false,closedPerson:"",URL});
  }
  assert.equal(previous.committed,true);
});

test("a damaged destination cannot hide a verified source command", async () => {
  const good=row("source");
  const damaged={...good,at:null};
  const old=originStore({},[good]);
  const current=originStore({[fresh]:JSON.stringify([damaged])});
  current.live=[damaged];
  await current.run("install",await old.run("read"));
  assert.deepEqual(current.live,[good]);
  assert.deepEqual(current.receipt,[good.id]);
});

test("a failed bridge call leaves a request even after the page forgets the seller", async () => {
  const source=readFileSync(new URL("dialer-web.mjs",import.meta.url),"utf8");
  const body=source.match(/\x60( +const marked = accountClosed[^\x60]+)\x60/)[1];
  const store=originStore();
  const order=[];
  await vm.runInNewContext("(async()=>{" + body.replace("<void>","") + "})()", {
    person:"seller", leaveIPhone() {}, forgetTyped(){order.push("forget");}, forgetPerson() {}, writesMirrored() {},
    window:{setTimeout(){},localStorage:store.localStorage},
    async accountClosed(){order.push("native");throw Error("unavailable");},
  });
  assert.deepEqual(order,["native","forget"]);
  assert.deepEqual(Array.from((await store.run("install")).retry),["seller"]);
});

test("consecutive changes keep the newer lead revision in either copy", async () => {
  const edit = (id, path, revision, state = "waiting") => ({
    ...row(id, path), state, body:JSON.stringify({command_id:id, expected_revision:revision, note:id})
  });
  for (const [a,b] of [[5,6],[6,5]]) {
    const changes = rev => [edit("note","notes",rev),edit("next","follow-up",rev)];
    const old = originStore({[legacy]:JSON.stringify(changes(a))}, changes(b));
    const now = originStore();
    const delivered = ["result"];
    for (let i=0;i<3;i++) {
      const result = await now.run("install",await old.run("read"));
      assert.equal(result.conflicts,0);
      for (const item of now.live) {
        assert.equal(JSON.parse(item.body).expected_revision,6);
        delivered.push(item.id);
      }
      now.live = [];
      delete now.localStorage[fresh];
    }
    assert.deepEqual(delivered,["result","note","next"]);
    const pair = [edit("id","notes",a,a===5?"check":"waiting"),edit("id","notes",b,b===5?"check":"waiting")];
    const check = originStore({},pair);
    await check.run("install");
    assert.equal(check.live[0].state,"check");
    assert.equal(JSON.parse(check.live[0].body).expected_revision,6);
    for (const other of [{identity:"b:team"},{method:"PATCH"},{url:row("id","stage").url},
        {body:pair[1].body.replace('"note":"id"', '"note":"more"')},
        {body:pair[1].body.replace(',"expected_revision":'+b,'')}]) {
      const conflict = originStore({},[pair[0],{...pair[1],...other}]);
      assert.equal((await conflict.run("install")).conflicts,1);
      assert.deepEqual(conflict.live,[]);
    }
  }
});

test("a cold start keeps only the current local call attempt in either store", async () => {
  const original = {...row("call","calls/phone"), localAttempt:"first"};
  const retry = {...original,localAttempt:"again"};
  for (const [local,mirror] of [[original,retry],[retry,original]]) {
    const now=originStore({[fresh]:JSON.stringify([local])});
    now.live=[mirror];
    now.closed=[["call:first",1]];
    await now.run("install");
    assert.deepEqual(now.live.map(item=>item.localAttempt),["again"]);
    now.localStorage[fresh+":closed"] = JSON.stringify([["call:again",2]]);
    await now.run("install");
    assert.equal(now.live.length,0);
  }
});
