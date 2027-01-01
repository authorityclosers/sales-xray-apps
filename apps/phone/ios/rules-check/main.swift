// Checks the iPhone app's plain sign-in rules with swiftc alone (no simulator):
//   swiftc -o "$TMPDIR/rules-check" ios/App/App/{SignInRules,CompanyPhone,CallReturn}.swift ios/rules-check/main.swift && "$TMPDIR/rules-check"
import Foundation
import JavaScriptCore

var failures = 0
func check(_ condition: Bool, _ name: String) {
    if condition { print("ok   \(name)") } else { failures += 1; print("FAIL \(name)") }
}

let flow = "0b8e7c1e-6f7a-4c1f-9d42-1a2b3c4d5e6f"
let start = URL(string: "https://salesxray.authorityclosers.com/v1/auth/google/start?action=authenticate&surface=sales_xray&return_path=%2Fauth%2Fcomplete%3Fflow%3D\(flow)")!

// Which loads the app takes over
check(SignInRules.isStart(start), "google start is taken over")
check(SignInRules.isStart(URL(string: "https://app.salesxray.in/v1/auth/facebook/start?a=1")!), "facebook start on app.salesxray.in")
check(SignInRules.isStart(URL(string: "https://salesxray-dev.authorityclosers.com/v1/auth/apple/start")!), "apple start on dev")
check(!SignInRules.isStart(URL(string: "https://salesxray.authorityclosers.com/v1/auth/pulse/start")!), "pulse stays in the web view")
check(!SignInRules.isStart(URL(string: "https://evil.example/v1/auth/google/start")!), "other hosts are left alone")
check(!SignInRules.isStart(URL(string: "http://salesxray.authorityclosers.com/v1/auth/google/start")!), "plain http is left alone")
check(!SignInRules.isStart(URL(string: "https://salesxray.authorityclosers.com/v1/auth/google/start/x")!), "only the exact path")
check(!SignInRules.isStart(URL(string: "https://salesxray.authorityclosers.com/leads")!), "app pages are left alone")
check(!SignInRules.isStart(SignInRules.withChallenge(start, challenge: "x")!), "a start with a challenge is not taken twice")

// Verifier and challenge: 43 base64url characters, and the RFC 7636 test vector
let verifier = SignInRules.newVerifier()
check(verifier.count == 43 && !verifier.contains("=") && !verifier.contains("+") && !verifier.contains("/"), "verifier is 43 base64url characters")
check(SignInRules.newVerifier() != verifier, "verifiers are random")
// Expected value from: printf %s <verifier> | openssl dgst -sha256 -binary | base64 | tr "+/" "-_" | tr -d =
check(SignInRules.challenge(for: "dBjftJeZ4CVP-mJ0d4fpE5Jdbr0MDIzgQ4WI6ZZ32Sk") == "K40AlSWT96HLgezBKtpyAgzqaPXDqUNFXHNaPlQXlKU", "challenge is base64url(SHA-256(verifier)), as the server checks")
check(SignInRules.challenge(for: verifier).count == 43, "challenge is 43 characters")

// The page's flow and origin
check(SignInRules.flow(ofStart: start) == flow, "flow is read from return_path")
check(SignInRules.flow(ofStart: URL(string: "https://salesxray.authorityclosers.com/v1/auth/google/start?return_path=%2Fhome")!) == nil, "no flow, no guess")
check(SignInRules.origin(of: start) == "https://salesxray.authorityclosers.com", "origin")
let challenged = SignInRules.withChallenge(start, challenge: "abc")!
check(URLComponents(url: challenged, resolvingAgainstBaseURL: false)!.queryItems!.contains { $0.name == "app_challenge" && $0.value == "abc" }, "challenge is appended")
check(SignInRules.flow(ofStart: challenged) == flow, "return_path survives")

// What comes back
check(SignInRules.outcome(of: URL(string: "com.authorityclosers.salesxray:/auth/return#code=AbC-123_x")!) == .code("AbC-123_x"), "a code is redeemed")
check(SignInRules.outcome(of: URL(string: "com.authorityclosers.salesxray:/auth/return#result=unavailable&flow=\(flow)")!) == .result("unavailable", flow: flow), "a result with its flow")
check(SignInRules.outcome(of: URL(string: "com.authorityclosers.salesxray:/auth/return#result=<script>")!) == .result("failed", flow: nil), "an odd result reads as failed")
check(SignInRules.outcome(of: URL(string: "com.authorityclosers.salesxray:/auth/return")!) == .result("failed", flow: nil), "nothing back reads as failed")
check(SignInRules.outcome(of: URL(string: "com.other:/auth/return#code=x")!) == nil, "another scheme is not ours")
check(SignInRules.outcome(of: URL(string: "com.authorityclosers.salesxray:/elsewhere#code=x")!) == nil, "another path is not ours")

// What the app sends
check(String(data: SignInRules.exchangeBody(code: "a+b/c=", verifier: "v_1-2"), encoding: .ascii) == "code=a%2Bb%2Fc%3D&verifier=v_1-2", "exchange body is form-encoded")
check(SignInRules.completeURL(origin: "https://app.salesxray.in", flow: flow, result: "failed")?.absoluteString == "https://app.salesxray.in/auth/complete?flow=\(flow)&auth_result=failed", "complete URL")
check(SignInRules.completeURL(origin: "https://app.salesxray.in", flow: nil, result: "Bad!")?.absoluteString == "https://app.salesxray.in/auth/complete?auth_result=failed", "complete URL never carries an odd result")

// Cancelled loads are quiet; real failures are not
check(SignInRules.isCancelledLoad(domain: NSURLErrorDomain, code: NSURLErrorCancelled), "cancelled load is quiet")
check(SignInRules.isCancelledLoad(domain: "WebKitErrorDomain", code: 102), "policy-interrupted load is quiet")
check(!SignInRules.isCancelledLoad(domain: NSURLErrorDomain, code: NSURLErrorNotConnectedToInternet), "offline still shows the error page")
check(!SignInRules.isCancelledLoad(domain: NSURLErrorDomain, code: NSURLErrorTimedOut), "a timeout still shows the error page")

check(SignInRules.isAppLink(URL(string: "https://app.salesxray.in/leads?lead=\(flow)")!), "canonical app links open their page")
for value in ["https://app.salesxray.in.evil.example/leads", "https://app-staging.salesxray.in/leads", "https://app.salesxray.in/v1/auth/google/callback", "https://user@app.salesxray.in/leads", "https://app.salesxray.in:443/leads"] {
    check(!SignInRules.isAppLink(URL(string: value)!), "untrusted or unscoped link is refused")
}

let invite = "https://app.salesxray.in/organisation/invites"
let link = invite + "?invite_id=" + flow
check(SignInRules.isAppLink(URL(string: link)!), "a company invitation opens its own page")
for route in ["/privacy", "/terms", "/data-deletion", "/help", "/contact", "/organisation/invites",
              "/help/your-data", "/leads?view=follow_ups", "/settings/security", "/analysis/calls"] {
    check(SignInRules.isAppLink(URL(string: "https://app.salesxray.in" + route)!), "company page opens in app")
}
for route in ["/analysis", "/analysis/new", "/leads/money", "/leads/fictional?tab=notes", "/leads?call=1",
              "/leads%2fmoney", "/settings/billing", "/pricing", "/checkout", "/ask-dipak", "/chats",
              "/practice", "/apps", "/settings/connected", "/recording", "/login?next=/plans", "/signup"] {
    check(!SignInRules.allowsNavigation(URL(string: "https://app.salesxray.in" + route)!), "other screens stay closed")
}
for url in [invite + "?invite_id=invalid", link + "&next=elsewhere", link + "&invite_id=" + flow,
            link + "#extra", link.replacingOccurrences(of: "https:", with: "http:"),
            link.replacingOccurrences(of: "/invites", with: "/invites/other")] {
    check(!SignInRules.isAppLink(URL(string: url)!), "only a single invitation ID is accepted")
}

let token = "SalesXrayApp/1.2.3 SalesXrayCompany/1"
check(CompanyPhone.applicationName(nil, version: "1.2.3") == token, "company version from the build")
check(CompanyPhone.applicationName("Mobile/1 SalesXrayApp/0.3 SalesXrayCompany/0", version: "1.2.3")
      == "Mobile/1 " + token, "only one version in the first request")

func bridge(_ origin: String) -> JSContext {
    let context = JSContext()!
    context.evaluateScript("var window = this, location = {origin:'\(origin)'};")
    context.evaluateScript(CompanyPhone.healthScript)
    return context
}
let page = bridge("https://app.salesxray.in")
check(page.evaluateScript("""
    const h = SXPhone.callLogHealth();
    h.state === 'unsupported' && h.v === 1 && h.lastCheckedAt === null && h.lastLoggedAt === null &&
    h.waiting === 0 && h.sim === 'single' && Array.isArray(h.sims) && h.sims.length === 0 &&
    !SXPhone.postMessage && !SXPhone.addEventListener
    """)?.toBool() == true, "health has no calls, controls or messaging channel")
check(page.evaluateScript("""
    h.state = 'on'; h.sims.push({});
    SXPhone.chooseSim('x').state === 'unsupported' && SXPhone.checkCallsNow().state === 'unsupported' &&
    SXPhone.callLogHealth().state === 'unsupported' && SXPhone.callLogHealth().sims.length === 0
    """)?.toBool() == true, "health cannot be enabled or mutated")
for origin in ["https://app.salesxray.in.example", "http://app.salesxray.in", "https://app.salesxray.in:8443"] {
    check(bridge(origin).evaluateScript("typeof SXPhone === 'undefined'")?.toBool() == true, "health stays on the app origin")
}

check(CallReturn.trusted(main: true, scheme: "https", host: "app.salesxray.in", port: 0), "main app frame accepted")
check(!CallReturn.trusted(main: false, scheme: "https", host: "app.salesxray.in", port: 0), "frames cannot dial")
check(!CallReturn.trusted(main: true, scheme: "http", host: "app.salesxray.in", port: 0), "no insecure dialing")
check(!CallReturn.trusted(main: true, scheme: "https", host: "app.salesxray.in.example", port: 0), "exact host required")
check(!CallReturn.trusted(main: true, scheme: "https", host: "app.salesxray.in", port: 8443), "no other port")
// Use the same scope and dispatch source as WebKit. A workspace switch can
// replace the page contents without navigating the web view.
page.evaluateScript("""
    var entry = { at: Date.now(), choices: { person_id: 'one', session_id: 'session', selected_tenant_id: 'a',
        workspaces: [{tenant_id: 'a', kind: 'organisation', sales_xray_enabled:true}, {tenant_id: 'b', kind: 'organisation', sales_xray_enabled:true}] } };
    var localStorage = { getItem: key => key === 'sx.last-access' ? JSON.stringify(entry) : null };
    var called = 0;
    var button = { isConnected:true, getClientRects: () => [1], click: () => called++ };
    var document = { querySelectorAll: () => [button] };
    function prepare() { return \(CompanyPhone.prepareCall); }
    const owner = prepare();
    function giveBack() { \(CompanyPhone.dispatchCall) }
    """)
check(page.evaluateScript("owner && giveBack() && !giveBack() && called === 1")?.toBool() == true,
      "open the manual form only once, without posting an attempt")
for change in ["entry.choices.selected_tenant_id = 'b'",
               "entry.choices.person_id = 'two'",
               "entry.choices.session_id = 'replacement'",
               "entry.at -= 86400000", "entry.choices.workspaces = []",
               "entry.choices.workspaces[0].sales_xray_enabled = false", "entry = null", "button.isConnected = false"] {
    page.evaluateScript("var saved = JSON.stringify(entry); prepare(); " + change)
    check(page.evaluateScript("giveBack() === false && called === 1")?.toBool() == true,
          "changed company, seller, session, lead or revoked access receives nothing")
    page.evaluateScript("entry = JSON.parse(saved); button.isConnected = true")
}

let digits = String(repeating: "0", count: 10)
check(CallReturn.destination("+" + digits)?.scheme == "tel" && CallReturn.destination(digits) != nil, "international and local")
for invalid in ["", "+", "++" + digits, digits + "#", "*" + digits, digits + ",", digits + digits, "tel:" + digits] {
    check(CallReturn.destination(invalid) == nil, "only plain dial strings")
}

let first = UUID(), other = UUID()
func attempt() -> CallReturn { CallReturn(lead: "lead", now: 1) }
var observed = attempt()
observed.opened(true)
observed.changed(first, outgoing: true, ended: false, now: 100)
observed.returned(active: [first], now: 150)
check(!observed.ready, "returning mid-call does not complete it")
observed.changed(first, outgoing: true, ended: true, now: 180)
observed.changed(first, outgoing: true, ended: true, now: 190)
check(observed.ready && observed.endedMs == 180, "one matching end")
check(!CompanyPhone.dispatchCall.contains("startedMs") && !CompanyPhone.dispatchCall.contains("endedMs")
      && !CompanyPhone.dispatchCall.contains("sx-iphone"), "no measured time or call event reaches the page")
observed.expire(at: CallReturn.freshness + 181)
check(!observed.ready, "stale return cleared")

for active: Set<UUID> in [[], [other], [first, other]] {
    var suspended = attempt()
    suspended.changed(first, outgoing: true, ended: false, now: 5)
    suspended.returned(active: active, now: 45_000)
    suspended.opened(true)
    check(suspended.discarded && !suspended.ready, "a missing or additional line is inconclusive")
}
for ended in [true, false] {
    var interrupted = attempt()
    interrupted.opened(true)
    interrupted.changed(first, outgoing: true, ended: false, now: 5)
    interrupted.changed(other, outgoing: false, ended: ended, now: 10)
    interrupted.changed(first, outgoing: true, ended: true, now: 25)
    check(interrupted.discarded && !interrupted.ready, "an interruption discards the whole attempt")
}
var delayed = attempt()
delayed.changed(first, outgoing: true, ended: false, now: 5)
delayed.changed(first, outgoing: true, ended: true, now: 30)
check(!delayed.ready, "wait for handoff confirmation")
delayed.opened(true)
check(delayed.ready, "accepted handoff with explicit end")
var refused = attempt()
refused.changed(first, outgoing: true, ended: false, now: 5)
refused.opened(false)
refused.returned(active: [], now: 30)
check(refused.discarded && !refused.ready, "refused handoff")
var cancelled = attempt()
cancelled.opened(true)
cancelled.returned(active: [], now: 10)
cancelled.changed(first, outgoing: true, ended: false, now: 11)
cancelled.changed(first, outgoing: true, ended: true, now: 50)
check(cancelled.discarded && !cancelled.ready, "cancel cannot attach a later call")
for (outgoing, ended, time) in [(false, false, 2), (true, true, 2), (true, false, CallReturn.matchWindow + 2)] {
    var unrelated = attempt()
    unrelated.opened(true)
    unrelated.changed(first, outgoing: outgoing, ended: ended, now: time)
    unrelated.returned(active: [], now: time + 10)
    check(unrelated.discarded && !unrelated.ready, "ignore incoming, end-only and late calls")
}

print(failures == 0 ? "all phone rules hold" : "\(failures) failed")
exit(failures == 0 ? 0 : 1)
