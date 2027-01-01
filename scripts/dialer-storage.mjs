// Run against the adapted application sources with no preparation document.
import assert from "node:assert/strict";
import {readFileSync} from "node:fs";
import {stripTypeScriptTypes} from "node:module";
import vm from "node:vm";

const read = file => readFileSync(process.argv[2] + "/" + file, "utf8");
function evaluate(source, env) {
  return vm.runInNewContext("{" + stripTypeScriptTypes(source.replace(/^import [^;]+;$/gm, "").replaceAll("export ", "")) + "}", env);
}
for (const first of ["a", "b"]) {
  const localStorage = {
    "sx-draft:lead": "earlier", "sx:task-titles": '["earlier"]',
    getItem(key) { return this[key] ?? null; }, setItem(key, value) { this[key] = value; }, removeItem(key) { delete this[key]; },
  };
  const env = {localStorage, location: {href: "https://app.salesxray.in/dashboard/"}, URL, Headers, AbortController,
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
