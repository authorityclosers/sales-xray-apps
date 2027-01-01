// Run against the adapted application sources with no preparation document.
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {stripTypeScriptTypes} from "node:module";
import vm from "node:vm";

const read = file => readFileSync(process.argv[2] + "/" + file, "utf8");
function evaluate(source, env) {
  return vm.runInNewContext("{" + stripTypeScriptTypes(source.replace(/^import .*;$/gm, "").replaceAll("export ", "")) + "}", env);
}
for (const first of ["a", "b"]) {
  const localStorage = {
    "sx-draft:lead": "earlier", "sx:task-titles": '["earlier"]',
    getItem(key) { return this[key] ?? null; }, setItem(key, value) { this[key] = value; }, removeItem(key) { delete this[key]; },
  };
  const env = {localStorage, location: {href: "https://app.salesxray.in/dashboard/"}, URL, Headers, AbortController,
    setTimeout, clearTimeout, sxClosedPerson: "closed", onWorkspaceChange() {}};
  env.window = env;
  const typed = evaluate(read("leads/typed-text.ts") + "\n;({claimTyped,forgetTyped})", env);
  const drafts = evaluate(read("leads/drafts.ts") + "\n;({readDraft,keepDraft})", env);
  for (const person of [first, first === "a" ? "b" : "a"]) {
    typed.claimTyped(person);
    assert.equal(drafts.readDraft("lead"), "");
    drafts.keepDraft("lead", "replacement");
    typed.forgetTyped();
    assert.equal(localStorage["sx-draft:lead"], "earlier");
    assert.equal(localStorage["sx:task-titles"], '["earlier"]');
  }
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
  localStorage["sx-writes:v1"] = JSON.stringify(first === "a" ? rows : []);
  const mirror = evaluate(read("sync/write-queue.ts") + "\n;INDEXED_MIRROR", env);
  env.indexedDB = {open() {
    const open = {result: {transaction: () => ({objectStore: () => ({get() {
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
