import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { runInNewContext } from "node:vm";
import test from "node:test";

const source = file => readFileSync(new URL("../App/App/" + file, import.meta.url), "utf8");
const phone = source("CompanyPhone.swift");
const rules = source("SignInRules.swift");
const pages = rules.split("static let pages: Set<String> = [")[1].split("]")[0];
const script = name => phone.split("static let " + name + ' = """')[1].split('"""')[0]
  .replace("\\(SignInRules.pages.sorted())", "[" + pages + "]");

test("block third-party requests and local telemetry before loading company pages", () => {
  const list = JSON.parse(script("contentRules"));
  // WebKit content rules support a subset of JavaScript regular expressions.
  for (const rule of list) assert.doesNotMatch(rule.trigger["url-filter"], /[|()]/);
  assert.ok(list.some(rule => rule.action.type === "block" && rule.trigger["load-type"]?.includes("third-party")
    && rule.trigger["url-filter"] === ".*"));
  for (const url of ["/v1/telemetry/events", "/v1/telemetry/taxonomy", "/clarity/tag/", "/replay/upload", "/analytics/send", "/tracking/events"]) {
    assert.ok(list.some(rule => rule.action.type === "block" && !rule.trigger["load-type"] &&
      new RegExp(rule.trigger["url-filter"]).test(url)), url);
  }
  const delegate = source("SignInHandoff.swift");
  assert.match(delegate, /guard SignInRules\.allowsNavigation\(url\)/);
  assert.match(delegate, /encodedContentRuleList: CompanyPhone\.contentRules/);
  assert.match(delegate, /userContentController\.add\(rules\)[\s\S]*protectedLoads = true/);
});

test("company routes stay scoped through in-page navigation and account refresh", async () => {
  const visited = [];
  const go = (_, title, path) => visited.push(path);
  const context = { URL, Response, location: new URL("https://app.salesxray.in/dashboard"),
    document: { addEventListener() {} }, history: { pushState: go, replaceState: go },
    fetch: async () => Response.json({ expanded_areas: true, issued: true }) };
  context.window = context;
  runInNewContext(script("navigation"), context);
  for (const path of ["/leads", "/leads?view=follow_ups", "/settings", "/privacy", "/help", "/contact",
    "/terms", "/data-deletion", "/organisation/invites"]) {
    context.history.pushState(null, "", path);
    assert.equal(visited.pop(), path);
  }
  for (const path of ["/leads/money", "/chats", "/settings/billing", "/ai-training", "/signup",
    "/analysis/new", "/leads/../pricing", "/checkout", "/apps", "https://example.org/leads"]) {
    context.history.replaceState(null, "", path);
    assert.equal(visited.length, 0);
  }
  assert.deepEqual(await (await context.fetch("/v1/me/company-access")).json(), { expanded_areas: false, issued: true });
  assert.equal((await (await context.fetch("/v1/me")).json()).expanded_areas, true);
});

test("the Settings choice uses an isolated handler and the same first-use explanation", () => {
  const tools = source("PhoneTools.swift");
  assert.match(tools, /contentWorld: \.defaultClient, name: "SXChoice"/);
  assert.match(tools, /message: CompanyPhone.explanation/);
  assert.match(tools, /if let owner \{\s+let calls = CXCallObserver/);
  assert.match(tools, /if enabled == false \{ reset\(\) \}/);
  assert.match(script("settings"), /if \(!event.isTrusted\) return/);
  assert.match(script("settings"), /\\\(explanation\)/);
  assert.doesNotMatch(script("dispatchCall"), /sx-iphone|fetch|localStorage\.setItem|startedMs|endedMs/);
});

test("a phone without a dialer has a manual fallback before consent or observation", () => {
  const tools = source("PhoneTools.swift");
  assert.match(tools, /if !UIApplication.shared.canOpenURL\(target\) \{\s+self.unavailable\(\)\s+return/);
  assert.match(tools, /You can still choose Log a call/);
  assert.match(source("SignInHandoff.swift"), /url.path == "\/help".*"\/help\/your-data"/);
});
