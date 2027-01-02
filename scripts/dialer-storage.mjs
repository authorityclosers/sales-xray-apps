// Run against the adapted application sources with no preparation document.
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {stripTypeScriptTypes} from "node:module";
import vm from "node:vm";

const read = file => readFileSync(process.argv[2] + "/" + file, "utf8");
// The server reads the door marker through last-access. Its queue dependency
// uses a React hook and must end the server import graph.
assert.match(read("sync/write-queue.ts"), /^"use client";/);
assert.doesNotMatch(read("last-access.ts"), /^"use client";/);
function evaluate(source, env) {
  return vm.runInNewContext("{" + stripTypeScriptTypes(source.replace(/^import [^;]+;$/gm, "").replaceAll("export ", "")) + "}", env);
}
for (const first of ["a", "b"]) {
  const localStorage = {
    "sx-draft:lead": "earlier", "sx:task-titles": '["earlier"]',
    getItem(key) { return this[key] ?? null; }, setItem(key, value) { this[key] = value; }, removeItem(key) { delete this[key]; },
  };
  const env = {localStorage, crypto, location: {href: "https://app.salesxray.in/dashboard/"}, URL, Headers, AbortController,
    setTimeout, clearTimeout, sxClosedPerson: "another,closed", onWorkspaceChange() {}};
  env.window = env;
  const typed = evaluate(read("leads/typed-text.ts") + "\n;({claimTyped,forgetTyped,typedKey})", env);
  env.typedKey = typed.typedKey;
  env.inPhoneApp = () => false;
  const drafts = evaluate(read("leads/drafts.ts") + "\n;({readDraft,keepDraft})", env);
  const picks = evaluate(read("leads/after-call-draft.ts") + "\n;({readAnswerState,keepAnswerState})", env);
  env.CustomEvent = class {};
  env.dispatchEvent = () => {};
  const questions = evaluate(read("leads/pending-answer.ts") + "\n;({answeredCallFor,callAnswered})", env);
  const callKey = {leadId:"lead", startedMs:1, endedMs:2};
  questions.answeredCallFor("team:" + first, "lead", 2);
  assert.equal(questions.callAnswered("team:" + first, callKey), true);
  assert.equal(questions.callAnswered("second:" + first, callKey), false);
  const other = first === "a" ? "b" : "a";
  questions.answeredCallFor("team:" + other, "otherLead", 3);
  assert.equal(questions.callAnswered("team:" + other, callKey), false);
  assert.equal(questions.callAnswered("team:" + first, callKey), true);
  localStorage["sx:typed-by"] = other;
  const set = localStorage.setItem;
  localStorage.setItem = () => { throw Error("full"); };
  typed.claimTyped(first, "team");
  assert.equal(drafts.readDraft("lead"), "");
  localStorage.setItem = set;
  drafts.keepDraft("lead", "private");
  picks.keepAnswerState("team:" + first, {key:"call", leadId:"lead"}, {note:"answer"});
  for (const [seller, team] of [[other,"team"],[first,"second"],[null,null]]) {
    typed.claimTyped(seller, team);
    assert.equal(drafts.readDraft("lead"), "");
    assert.equal(picks.readAnswerState("team:" + first, "call"), null);
    drafts.keepDraft("lead", "other");
  }
  typed.claimTyped(first, "team");
  assert.equal(drafts.readDraft("lead"), "private");
  assert.equal(picks.readAnswerState("team:" + first, "call").note, "answer");
  typed.forgetTyped();
  typed.claimTyped(first, "team");
  assert.equal(drafts.readDraft("lead"), "");
  typed.claimTyped(other, "team");
  assert.equal(drafts.readDraft("lead"), "other");
  assert.equal(localStorage["sx-draft:lead"], "earlier");
  assert.equal(localStorage["sx:task-titles"], '["earlier"]');
  const sent = [];
  env.fetch = async (url, init) => {
    sent.push([url, JSON.parse(init.body)]);
    return {ok: true};
  };
  const queue = evaluate(read("sync/write-queue.ts") +
    "\n;({sendWrite,setWriteIdentity,unsentWrites,replayWrites,setWriteMirror,loadWriteMirror})", env);
  const call = {url: "/v1/lead-desk/leads/lead/calls/phone/", method: "POST", state: "waiting",
    at: Date.now(), nextAt: 0, identity: "a:team", id: "call", body: '{"duration_seconds":47,"command_id":"call"}'};
  const rows = [call, {...call, id:"log", url:"/v1/lead-desk/phone-log"},
    {...call, id:"bad", body:"{"}, {...call, id:"foreign", identity:"b:team"},
    {...call, id:"deleted", identity:"closed:team"}];
  localStorage["sx-writes:v1"] = JSON.stringify([{...call, id:"old"}]);
  localStorage["sx-company-writes:v1"] = JSON.stringify(first === "a" ? rows : []);
  const mirror = evaluate(read("sync/write-queue.ts") + "\n;INDEXED_MIRROR", env);
  env.indexedDB = {open(name) {
    assert.equal(name, "sx-company-writes");
    const open = {result: {transaction: () => ({objectStore: () => ({get(key) {
      if (key === "closed") return {result:[]};
      const read = {result: rows};
      queueMicrotask(() => read.onsuccess());
      return read;
    }})})}};
    queueMicrotask(() => open.onsuccess());
    return open;
  }};
  queue.setWriteMirror({read: () => mirror.read(), async write() {}});
  await queue.loadWriteMirror();
  queue.setWriteIdentity("closed:team");
  assert.equal(queue.unsentWrites().length, 0);
  await queue.replayWrites({force:true});
  queue.setWriteIdentity("a:team");
  assert.equal(queue.unsentWrites().length, 1);
  await queue.replayWrites({force:true});
  assert.deepEqual(sent, [[call.url, {command_id:"call"}]]);
  await assert.rejects(queue.sendWrite("/v1/lead-desk/phone-log", {method:"POST", body:call.body}));
  await queue.sendWrite(call.url, {method:"POST", body:call.body});
  assert.deepEqual(sent, [[call.url, {command_id:"call"}], [call.url, {command_id:"call"}]]);
  queue.setWriteIdentity("b:team");
  assert.equal(queue.unsentWrites().length, 1);
}
console.log("Verified scoped replay and draft isolation without preparation");

// Exercise the actual exported queue and editor callbacks in separate documents.
const key = "sx-company-writes:v1";
const lead = "11111111-1111-4111-8111-111111111111";
const url = "/v1/lead-desk/leads/" + lead + "/notes";
const post = id => ({method:"POST", body:JSON.stringify({command_id:id, note:id})});
function page(owner, storage = {}, disk = {}) {
  const localStorage = {
    getItem(k) { return storage[k] ?? null; },
    setItem(k, v) { if (disk.full && k === key) throw Error("full"); storage[k] = v; },
    removeItem(k) { delete storage[k]; },
  };
  // A transaction exposes its writes only at completion. Allow individual
  // reads to abort and a write to remain outstanding across a navigation.
  const indexedDB = {open() {
    const request = {result: {transaction(_store, mode) {
      const tx = {objectStore: () => ({
        get(k) {
          if (k === "closed") return {result:disk.closed};
          const result = {result: disk.rows};
          queueMicrotask(() => {
            if (disk[mode] > 0) {
              disk[mode]--;
              result.onerror?.();
              tx.onabort?.();
            } else result.onsuccess();
          });
          return result;
        },
        put(rows, k) {
          if (k === "closed") { tx.closed = structuredClone(rows); return; }
          const complete = () => { disk.rows = structuredClone(rows); disk.closed = tx.closed; tx.oncomplete(); };
          if (disk.delay) disk.release = complete;
          else queueMicrotask(complete);
        },
      })};
      return tx;
    }}};
    queueMicrotask(() => request.onsuccess());
    return request;
  }};
  const timers = new Map();
  const visits = [];
  const env = { localStorage, indexedDB, URL, Headers, AbortController, Event, crypto, performance, onWorkspaceChange() {},
    location: { href:"https://app.salesxray.in/leads/", replace:path => visits.push(path) },
    document: {documentElement: {setAttribute() {}}, body:{}}, dispatchEvent() {},
    setTimeout(fn, ms) { timers.set(ms, fn); return ms; }, clearTimeout(ms) { timers.delete(ms); },
    fetch: async () => { throw Error("offline"); } };
  env.window = env;
  const module = (file, names) => evaluate(read(file) + "\n;({" + names + "})", env);
  const q = module("sync/write-queue.ts", "sendWrite,loadWriteMirror,writesMirrored,setWriteIdentity,replayWrites,unsentWrites,discardWrite,resendWrite,writesNow,stopWrites,finishWrites,startEdit");
  const typed = module("leads/typed-text.ts", "claimTyped,typedKey");
  Object.assign(env, typed, q);
  const drafts = module("leads/drafts.ts", "readDraft,keepDraft,wordsLeft,draftAddress");
  Object.assign(env, drafts);
  function enter(person) {
    typed.claimTyped(person, "team");
    q.setWriteIdentity(person + ":team");
  }
  enter(owner);
  return {q, env, enter, module, timers, visits, storage, disk};
}

for (const first of ["a","b"]) {
  const second = first === "a" ? "b" : "a";
  const person = {person_id:first, session_id:"one", selected_tenant_id:"team"};
  for (const next of [null, {...person,person_id:second}, {...person,selected_tenant_id:"other"}, {...person,session_id:"two"}]) {
    const {module, visits, env, timers, q} = page(first, {}, {delay:true});
    const {sameDocument} = module("last-access.ts", "sameDocument");
    assert.ok(sameDocument(null) && sameDocument(null) && sameDocument(person) && sameDocument(person));
    await q.sendWrite(url, post("pending"));
    for (let i=0;i<3;i++) assert.equal(sameDocument(next), false);
    assert.equal(env.document.body.inert, true);
    assert.equal(visits.length, 0);
    timers.get(1000)();
    await new Promise(setImmediate);
    assert.equal(visits.length, 1);
    assert.equal(q.unsentWrites().length, 0);
  }

  const {q, env, enter} = page(first);
  await q.sendWrite(url, {method:"POST", body: JSON.stringify({command_id:"note", note:"text", expected_revision:1})});
  env.fetch = async () => ({ok:false, status:409});
  await q.replayWrites({force:true});
  await q.writesMirrored();
  assert.equal(q.unsentWrites()[0].state, "check");
  let release;
  env.fetch = () => new Promise(resolve => { release = resolve; });
  const resending = q.resendWrite("note");
  enter(second);
  release(Response.json({lead:{revision:2}}));
  assert.equal(await resending, false);
  await assert.rejects(q.sendWrite(url, post("note")));
  q.discardWrite("note");
  assert.equal(await q.resendWrite("note"), false);
  enter(first);
  assert.equal(q.unsentWrites()[0].id, "note");
  assert.equal(q.unsentWrites()[0].state, "check");

  for (const result of ["late", "timeout", "no further typing", "accepted"]) {
    const {env, enter, q, timers} = page(first);
    const draft = "note:" + lead;
    const address = env.draftAddress(draft);
    env.keepDraft(draft, "first");
    let reply;
    env.fetch = () => new Promise(resolve => { reply = resolve; });
    const save = q.sendWrite(url, post("first"));
    const latest = result === "no further typing" ? "first" : "first more";
    env.keepDraft(draft, latest);
    enter(second);
    env.keepDraft(draft, "second");
    if (result === "timeout") timers.get(10000)();
    else reply({ok:result === "accepted", status:result === "accepted" ? 200 : 503});
    await save;
    env.keepDraft(draft, env.wordsLeft(latest, "first"), address);
    assert.equal(env.readDraft(draft), "second");
    enter(first);
    assert.equal(env.readDraft(draft), latest);
  }
}
console.log("Verified document replacement, queue ownership and late draft completions in both orders");

for (const type of ["notes", "dispose", "calls/phone"]) {
  const {q, timers, disk} = page("a", {}, {full:true, delay:true});
  const send = () => q.sendWrite(url.replace(/notes$/,type), post(type));
  const pending = send();
  await new Promise(setImmediate);
  assert.ok(disk.release && timers.has(2000));
  timers.get(2000)();
  assert.equal((await pending).onDevice, false);
  assert.equal(q.writesNow().storageFull, true);
  assert.equal(disk.rows, undefined);
  disk.delay = false;
  disk.release();
  await q.writesMirrored();
  assert.equal(q.writesNow().storageFull, false);
  assert.equal((await send()).onDevice, true);
  await q.writesMirrored();
  assert.equal(disk.rows.length, 1);
}
const disk = {full:true};
const firstPage = page("a", {}, disk);
assert.equal((await firstPage.q.sendWrite(url,post("first"))).onDevice, true);
await firstPage.q.writesMirrored();
assert.equal(disk.rows[0].id, "first");
Object.assign(disk, {full:false, readonly:2, readwrite:1});
const secondPage = page("a", {}, disk);
await secondPage.q.loadWriteMirror();
assert.equal(secondPage.q.unsentWrites().length, 0);
await secondPage.q.sendWrite(url,post("second"));
await secondPage.q.writesMirrored();
assert.equal(disk.readwrite, 0);
assert.deepEqual(disk.rows.map(row => row.id), ["first","second"]);
const restart = page("a", secondPage.storage, disk);
await restart.q.loadWriteMirror();
const delivered = [];
restart.env.fetch = async (_url, init) => {
  delivered.push(JSON.parse(init.body).command_id);
  return {ok:true};
};
await restart.q.replayWrites({force:true});
await restart.q.writesMirrored();
assert.deepEqual(delivered, ["first","second"]);
assert.deepEqual(disk.rows, []);
console.log("Verified durable saves and recovery after failed mirror reads");

for (const mode of ["direct", "refused", "dismissed", "replayed"]) {
  const {env,q,disk,storage} = page("a");
  let stale;
  env.fetch = async () => {
    stale = JSON.parse(storage[key])[0];
    return {ok:mode === "direct", status:mode === "refused" ? 422 : 503};
  };
  await q.sendWrite(url, post(mode));
  if (mode === "dismissed" || mode === "replayed") {
    env.fetch = async () => ({ok:mode === "replayed", status:409});
    await q.replayWrites({force:true});
    if (mode === "dismissed") q.discardWrite(mode);
  }
  await q.writesMirrored();
  assert.equal(stale.id,mode);
  assert.ok(stale.localAttempt);
  const receipt = mode + ":" + stale.localAttempt;
  assert.equal(JSON.parse(storage[key + ":closed"])[0][0],receipt);
  assert.equal(disk.closed[0][0],receipt);
  assert.equal(disk.rows.length,0);
  const legacy = {...stale};
  delete legacy.localAttempt;
  const old = page("a",{[key]:JSON.stringify([legacy])},{closed:[[mode,Date.now()]]});
  await old.q.loadWriteMirror();
  assert.equal(old.q.unsentWrites().length,0);
  const next = page("a", {[key]:JSON.stringify([stale])}, disk);
  await next.q.loadWriteMirror();
  assert.equal(next.q.unsentWrites().length,0);
}
console.log("Verified queue removal receipts in both stores");

for (const path of [url,url.replace(/notes$/,"dispose")]) {
  const {env,q,disk,timers} = page("a", {}, {full:true, delay:true});
  const sends = [];
  env.fetch = async (_url, init) => {
    sends.push(JSON.parse(init.body).command_id);
    return {ok:true};
  };
  let cleared = 0;
  const start = () => q.startEdit("a:team:lead", () => { cleared++; }, () => false);
  const edit = start();
  const pending = q.sendWrite(path,post(edit.command));
  await new Promise(setImmediate);
  timers.get(2000)();
  assert.equal((await pending).onDevice,false);
  edit.finish();
  assert.equal(cleared,0);
  disk.full = false;
  assert.equal(start(),null);
  await q.replayWrites({force:true});
  assert.deepEqual(sends,[edit.command]);
  disk.delay = false;
  disk.release();
  await q.writesMirrored();
  assert.equal(cleared,1);
  assert.deepEqual(disk.rows,[]);
}
console.log("Verified one command and one editor completion after retry");

for (const mode of ["stored", "recovered", "draft", "unavailable"]) {
  const {env,q,module,disk,visits} = page("a",{}, {full:mode !== "stored",delay:true});
  const access = module("last-access.ts","sameDocument");
  access.sameDocument({person_id:"a",session_id:"s",selected_tenant_id:"team"});
  let elapsed = 0, cleared = 0, rescued = 0;
  const lines = [];
  env.performance = {now:() => elapsed};
  env.document.createElement = () => ({setAttribute(){}, set textContent(value) { lines.push(value); }});
  env.document.documentElement.append = () => {};
  env.setTimeout = (fn,ms) => {
    if (ms <= 1000 || elapsed >= 8000) setImmediate(() => {
      elapsed += ms;
      if (mode === "recovered" && elapsed >= 2500) disk.full = false;
      fn();
    });
  };
  const edit = q.startEdit("a:team:lead", () => { cleared++; }, () => { rescued++; return mode === "draft"; });
  env.fetch = () => new Promise(() => {});
  void q.sendWrite(url,post(edit.command));
  assert.equal(access.sameDocument(null),false);
  assert.equal(env.document.body.inert,true);
  assert.equal(visits.length,0);
  for (let i=0;i<50 && !visits.length;i++) await new Promise(setImmediate);
  assert.equal(visits.length,1);
  assert.equal(cleared,Number(["stored","recovered"].includes(mode)));
  assert.equal(rescued,1-cleared);
  assert.equal(elapsed,{stored:1000,recovered:2500,draft:8000,unavailable:10000}[mode]);
  assert.equal(lines.some(line => line.includes("couldn’t")),mode==="unavailable");
}
console.log("Verified bounded handoff, delayed recovery, draft fallback and warning");

// Simulate replacement by creating a new page over the same two stores.
for (const denied of ["never", "once", "always", "silent"]) {
  const {env,module,storage,q,visits} = page("a");
  let attempts = 0, native = 0, ended;
  const marker = "sx.pending-logout";
  const save = env.localStorage.setItem;
  env.localStorage.setItem = (k,v) => {
    if (k === marker && denied !== "never" && (++attempts === 1 || denied !== "once")) {
      if (denied === "silent") return;
      throw Error("full");
    }
    save(k,v);
  };
  const noop = () => {};
  Object.assign(env,{sessionStorage:env.localStorage,forgetRedirectSignIn:noop,forgetSignInResult:noop,
    forgetFreshSignIn:noop,dropEarlyReads:noop,rememberSubmission:noop,rememberPendingUpload:noop,
    rememberDoor:noop,clearLegacySpeakerProfiles:noop,leaveIPhone:noop,pushReset:noop,
    forgetPerson:()=>env.forgetAccess(), clearOfflineSession:()=>{ native++; return new Promise(resolve=>{ ended=resolve; }); }});
  Object.assign(env,module("last-access.ts","closeDocument,forgetAccess"));
  Object.assign(env,module("company-signout.ts","deferLogout,pendingLogout"));
  const nav=read("account-navigation.tsx");
  const {leaveOffline}=evaluate(nav.slice(nav.indexOf("function forgetAccountHints()"),nav.indexOf("/**\n * Confirm the server"))+"\n;({leaveOffline})",env);
  await q.sendWrite(url,post("unsent"));
  const leaving=leaveOffline(null,false);
  await new Promise(setImmediate);
  assert.equal(native,1,"the phone ends the session");
  assert.deepEqual(visits,[]);
  ended();
  await leaving;
  assert.deepEqual(visits,["/login/"]);
  const fresh=page("a",storage);
  const signout=fresh.module("company-signout.ts","pendingLogout");
  assert.equal(signout.pendingLogout(),["never","once"].includes(denied));
  assert.equal(fresh.q.unsentWrites()[0].id,"unsent");
}
console.log("Verified fresh sign-out after transient, permanent and silent storage failure");

// The phone could not answer: the retry stays until a later try succeeds.
for (const full of [true, false]) {
  const {env,module,visits} = page("a");
  const save = env.localStorage.setItem;
  env.localStorage.setItem = (k,v) => { if (full && k === "sx.pending-logout") throw Error("full"); save(k,v); };
  let working = false, native = 0, server = 0, status = 0;
  const shown = [], noop = () => {};
  env.document.createElement = () => {
    const made = {style:{}, remove() { shown.splice(shown.indexOf(made),1); }};
    return made;
  };
  env.document.documentElement.append = made => shown.push(made);
  env.fetch = async () => { server++; if (!status) throw Error("offline"); return {status}; };
  Object.assign(env,{sessionStorage:env.localStorage,forgetRedirectSignIn:noop,forgetSignInResult:noop,
    forgetFreshSignIn:noop,dropEarlyReads:noop,rememberSubmission:noop,rememberPendingUpload:noop,
    rememberDoor:noop,clearLegacySpeakerProfiles:noop,leaveIPhone:noop,pushReset:noop,forgetIPhoneAddress:noop,
    navigator:{},AbortSignal,forgetPerson:()=>env.forgetAccess(),
    clearOfflineSession:async()=>{ native++; if (!working) throw Error("failed"); }});
  Object.assign(env,module("last-access.ts","closeDocument,forgetAccess"));
  Object.assign(env,module("company-signout.ts","deferLogout,finishLogout"));
  const nav=read("account-navigation.tsx");
  const {leaveOffline,requestSalesXrayLogout}=evaluate(nav.slice(nav.indexOf("function forgetAccountHints()"),
    nav.indexOf("/**\n * Server-confirmed"))+"\n;({leaveOffline,requestSalesXrayLogout})",env);
  await leaveOffline(null,false);
  assert.equal(shown.length,1,"a retry is offered");
  assert.match(shown[0].style.cssText ?? "",/position:fixed;top:40%;left:16px;right:16px;/,"the retry is on the visible screen");
  assert.deepEqual(visits,[]);
  shown[0].onclick();
  for (let i=0;i<20;i++) await new Promise(setImmediate);
  assert.equal(shown.length,1);
  assert.equal(native,2);
  assert.deepEqual(visits,[]);
  working = true;
  shown[0].onclick();
  for (let i=0;i<20;i++) await new Promise(setImmediate);
  assert.equal(shown.length,0);
  assert.deepEqual(visits,["/login/"]);
  // A confirmed sign-out needs neither the phone nor the mark.
  const before = native;
  status = 204;
  await requestSalesXrayLogout(null,false,true);
  assert.equal(server,3);
  assert.equal(native,before);
}
console.log("Verified sign-out retry and confirmed sign-out");

// Once this document is closing, an upload no longer asks to stay.
{
  const source = read("hooks/upload-session.tsx");
  const guard = source.match(/private readonly confirmLeave = (\(event: BeforeUnloadEvent\) => \{[^]*?\n  \});/)?.[1];
  assert.ok(guard);
  const {env,module,visits} = page("a");
  const confirmLeave = evaluate("(" + guard + ")",env);
  const stays = () => {
    let asked = false;
    confirmLeave({preventDefault() { asked = true; }});
    return asked;
  };
  env.location.replace = path => { if (!stays()) visits.push(path); };
  const access = module("last-access.ts","sameDocument");
  access.sameDocument({person_id:"a",session_id:"s",selected_tenant_id:"team"});
  assert.equal(stays(),true);
  assert.equal(access.sameDocument(null),false);
  for (let i=0;i<20;i++) await new Promise(setImmediate);
  assert.deepEqual(visits,["/login/"],"the closing document is replaced");
}
console.log("Verified document replacement during an upload");

for (const status of [403,404]) for (const queued of [false,true]) {
  const {env,storage,q,disk,module}=page("a");
  if (queued) await q.sendWrite(url,post("ahead"));
  let release;
  env.fetch=async (_url,init)=>JSON.parse(init.body).command_id==="ahead"
    ? new Response("{}") : new Promise(resolve=>{release=resolve;});
  const pending=q.sendWrite(url,post("late"));
  await new Promise(setImmediate);
  const leaving=module("last-access.ts","closeDocument").closeDocument();
  release(new Response("{}",{status}));
  await pending;await leaving;await q.writesMirrored();
  const next=page("b",storage,disk);
  await next.q.loadWriteMirror();
  assert.equal(next.q.unsentWrites().length,0);
  next.enter("a");
  const check=next.q.unsentWrites();
  assert.equal(check.length,1);
  assert.equal(check[0].state,"check");
  assert.equal(check[0].status,status);
  assert.equal(disk.rows[0].id,"late");
}
console.log("Verified owner review after hidden direct and awaited refusals");

for (const status of [403,404]) {
  const {env,storage,q,disk}=page("a");
  const phone=url.replace(/notes$/,"calls/phone");
  let stale;
  env.fetch=async()=>{ stale=JSON.parse(storage[key])[0];return new Response("{}",{status}); };
  const call={method:"POST",body:JSON.stringify({command_id:"same"})};
  assert.equal((await q.sendWrite(phone,call)).kind,"refused");
  await q.writesMirrored();
  env.fetch=async()=>{throw Error("offline");};
  assert.equal((await q.sendWrite(phone,call)).onDevice,true);
  await q.writesMirrored();
  assert.equal(disk.rows.length,1);
  storage[key]=JSON.stringify([stale]);
  const next=page("a",storage,disk);
  await next.q.loadWriteMirror();
  const sent=[];
  next.env.fetch=async (_url,init)=>{sent.push(JSON.parse(init.body));return new Response("{}");};
  await next.q.replayWrites({force:true});await next.q.writesMirrored();
  assert.deepEqual(sent,[{command_id:"same"}]);
  assert.equal(disk.rows.length,0);
  const again=page("a",{[key]:JSON.stringify([stale])},disk);
  await again.q.loadWriteMirror();
  assert.equal(again.q.unsentWrites().length,0);
}
console.log("Verified new call attempt with original server command and old copies suppressed");

// A second copy of a request can still be out when its command is tried again.
// Its answer belongs to the earlier local attempt only.
for (const answer of [200,403,404,422,503,"timeout"]) for (const form of ["calls/phone","lead"]) {
  const {env,storage,q,disk,timers}=page("a");
  const path=form==="lead" ? "/v1/lead-desk/leads" : url.replace(/notes$/,form);
  const body=phone=>({method:"POST",body:JSON.stringify({command_id:"same",...(form==="lead"?{phone}:{})})});
  const replies=[];
  env.fetch=()=>new Promise(resolve=>{replies.push(resolve);});
  const first=q.sendWrite(path,body("before"));
  await new Promise(setImmediate);
  const replay=q.replayWrites({force:true});
  await new Promise(setImmediate);
  assert.equal(replies.length,2);
  replies[0](new Response("{}",{status:form==="lead"?422:404}));
  assert.equal((await first).kind,"refused");
  env.fetch=async()=>{throw Error("offline");};
  assert.equal((await q.sendWrite(path,body("corrected"))).onDevice,true);
  const kept=storage[key];
  if (answer==="timeout") timers.get(30000)();
  else replies[1](new Response("{}",{status:answer}));
  await replay;await q.writesMirrored();
  assert.equal(storage[key],kept,form+" after a late "+answer);
  assert.equal(JSON.stringify(disk.rows),kept);
  if (form!=="lead") await q.sendWrite(url.replace(/notes$/,"dispose"),post("result"));
  await q.writesMirrored();
  const next=page("a",storage,disk);
  await next.q.loadWriteMirror();
  const sent=[];
  next.env.fetch=async (_url,init)=>{sent.push(JSON.parse(init.body));return new Response("{}");};
  await next.q.replayWrites({force:true});await next.q.writesMirrored();
  assert.deepEqual(sent,form==="lead" ? [{command_id:"same",phone:"corrected"}]
    : [{command_id:"same"},{command_id:"result",note:"result"}]);
  assert.deepEqual(disk.rows,[]);
}
// An accepted copy of a change that has already left still moves the next one on.
{
  const {env,q}=page("a");
  const edit=id=>({method:"POST",body:JSON.stringify({command_id:id,note:id,expected_revision:5})});
  const replies=[], sent=[];
  env.fetch=(_url,init)=>new Promise(resolve=>{sent.push(JSON.parse(init.body));replies.push(resolve);});
  const first=q.sendWrite(url,edit("one"));
  await new Promise(setImmediate);
  const second=q.sendWrite(url,edit("two"));
  await new Promise(setImmediate);
  for (const reply of replies.slice()) { reply(Response.json({lead:{revision:6}})); await new Promise(setImmediate); }
  assert.equal((await first).kind,"sent");
  for (let i=0;i<20 && sent.length<3;i++) await new Promise(setImmediate);
  assert.equal(sent[2].command_id,"two");
  assert.equal(sent[2].expected_revision,6);
  replies[2](Response.json({}));
  assert.equal((await second).kind,"sent");
}
console.log("Verified late answers stay with their own local attempt");

// Use the request functions called by the forms with the same command on correction.
const client = read("leads/leads-client.ts");
function section(start, end) {
  const i = client.indexOf(start), j = client.indexOf(end, i);
  assert.ok(i >= 0 && j > i);
  return client.slice(i,j);
}
const actions = section("export class LeadsError", "const FALLBACK")
  + section("export const KEPT_MESSAGE", "const NO_ANSWER")
  + section("async function request<T>", "/** The same request and body helpers")
  + section("function newTask(", "/** A task a manager")
  + section("export function addLead(", "export type LeadFields");
for (const status of [422,409]) for (const form of ["lead","task","reminder"]) {
  const {env,q,storage,disk} = page("a");
  Object.assign(env,{API:"/v1/lead-desk", READ_WAIT_MS:20000, DOMException, inTime:x=>x,
    dropAhead(){},forgetSharedReads(){}});
  const api=evaluate(stripTypeScriptTypes(actions,{mode:"transform"})+"\n;({addLead,addTask,addOwnTask})",env);
  const id=crypto.randomUUID();
  const submit=text=>form==="lead" ? api.addLead({phone:text},id)
    : form==="task" ? api.addTask(lead,{title:text},id) : api.addOwnTask({title:text},id);
  let stale;
  env.fetch=async()=>{ stale=JSON.parse(storage[key])[0]; return Response.json({detail:"Edit"},{status}); };
  await assert.rejects(submit("before"),e=>e.status===status);
  await q.writesMirrored();
  env.fetch=async()=>{throw Error("offline");};
  await assert.rejects(submit("corrected"),e=>e.kept===true);
  await q.writesMirrored();
  assert.equal(disk.rows.length,1,form+" after "+status);
  const saved=JSON.parse(storage[key])[0];
  assert.equal(saved.id,id);
  storage[key]=JSON.stringify([stale]);
  const next=page("a",storage,disk);
  await next.q.loadWriteMirror();
  const delivered=[];
  next.env.fetch=async (path,init)=>{delivered.push([path,JSON.parse(init.body)]);return Response.json({});};
  await next.q.replayWrites({force:true});await next.q.writesMirrored();
  assert.deepEqual(delivered,[[saved.url,JSON.parse(saved.body)]]);
  assert.equal(delivered[0][1].command_id,id);
  assert.equal(delivered[0][1][form==="lead"?"phone":"title"],"corrected");
  const last=page("a",{[key]:JSON.stringify([saved])},disk);
  await last.q.loadWriteMirror();
  assert.equal(last.q.unsentWrites().length,0);
}
console.log("Verified corrected leads, tasks and reminders across offline restart");
