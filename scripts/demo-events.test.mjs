import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import vm from "node:vm";

test("a dial and a hand entry have separate call evidence", async () => {
  const window = {};
  const context = {window, crypto, URL, Response, location: {href: "https://example.invalid/"},
    sessionStorage: {getItem: () => "active"}, navigator: {}};
  for (const name of ["company", "pictures"]) {
    const file = new URL("../apps/phone/android/app/src/dialer/androidTest/assets/" + name + ".js", import.meta.url);
    vm.runInNewContext(readFileSync(file, "utf8"), context);
  }
  const request = async (path, body) =>
    (await window.fetch("/v1/lead-desk/leads" + path, {body: JSON.stringify(body)})).json();
  const path = "/" + (await request("")).leads[0].lead_id;
  const now = Date.now();
  const dial = (await request(path + "/calls/phone", {command_id: crypto.randomUUID()})).events[0];
  assert.ok(Date.parse(dial.at) >= now && Date.parse(dial.at) <= Date.now());
  assert.equal(dial.estimated, true);
  for (const key of ["via", "app_call_id", "duration_seconds", "confirmation", "connected", "outcome"])
    assert.equal(dial[key], null);
  const result = await request(path + "/dispose", {connected: true, stage: "follow_up"});
  assert.equal(result.events[0].connected, true);
  assert.deepEqual(result.events[1], dial);
  for (const connected of [false, true]) {
    const body = {command_id: crypto.randomUUID(), tracked_started_at: new Date(now - 1000).toISOString()};
    const entry = (await request(path + "/calls/phone", body)).events[0];
    assert.equal(entry.at, body.tracked_started_at);
    assert.equal(entry.app_call_id, body.command_id);
    assert.equal(entry.via, "phone");
    assert.equal(entry.confirmation, "not_confirmed");
    assert.equal(entry.outcome, "unknown");
    const saved = await request(path + "/calls/" + entry.event_id + "/confirmation", {connected});
    assert.equal(saved.events[0].confirmation, "manual");
    assert.equal(saved.events[0].connected, connected);
    assert.equal(saved.events[0].outcome, connected ? "connected" : "not_connected");
    assert.equal(saved.events[0].duration_seconds, null);
  }
});

test("all six lead pages and both Calls rows open their own history", async () => {
  const window = {};
  const context = {window, crypto, URL, Response, location: {href: "https://example.invalid/"},
    sessionStorage: {getItem: () => "active"}, navigator: {}};
  for (const name of ["company", "pictures"]) {
    const file = new URL("../apps/phone/android/app/src/dialer/androidTest/assets/" + name + ".js", import.meta.url);
    vm.runInNewContext(readFileSync(file, "utf8"), context);
  }
  const get = async path => {
    const response = await window.fetch("/v1/lead-desk" + path);
    assert.equal(response.status, 200);
    return response.json();
  };
  const {leads} = await get("/leads");
  const {calls} = await get("/company-calls");
  assert.equal(leads.length, 6);
  assert.equal(calls.length, 2);
  for (const lead of leads) {
    const detail = await get("/leads/" + lead.lead_id);
    assert.deepEqual(detail.lead, lead);
    assert.equal(detail.phone, lead.phone);
    assert.equal(detail.events.length, lead.calls);
  }
  for (const call of calls) {
    const detail = await get("/leads/" + call.leadId);
    assert.equal(detail.lead.name, call.name);
    assert.equal(detail.events[0].at, call.at);
    assert.equal(detail.events[0].event_id, call.id);
    assert.equal(detail.events[0].connected, call.outcome === "connected");
  }
  assert.equal(window.writes.length, 0);
});
