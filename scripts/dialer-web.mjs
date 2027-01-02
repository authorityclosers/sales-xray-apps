// Changes only the disposable export. Stop on upstream edits to the affected paths.
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const app = join(process.argv[2], "apps/sales-xray-web/app");
function edit(path, before, after, count = 1) {
  const file = join(app, path);
  const source = readFileSync(file, "utf8");
  if (source.split(before).length !== count + 1) throw Error("Check dialer integration in " + path + " near " + before.slice(0, 32));
  writeFileSync(file, source.replaceAll(before, () => after));
}

const manual = "This version does not read your phone's call history. If you called outside the app, open the lead and log the call by hand.";
edit("company-door.tsx", "Save calls to leads automatically.", "Call a lead, then save how it went.");
const home = "calls/company-calls.tsx";
edit(home, 'history\n                  ? "Saved to leads automatically"\n                  : "Saved to leads"', '"Saved to leads"');
edit(home, 'history\n                  ? "Calls with your company’s leads will appear here after your phone checks."\n                  : "Open a lead and tap Log a call. Saved calls will appear here."', JSON.stringify(manual));
edit("leads/call-hint.tsx", "Calls made here are logged, with their recording.", manual);
edit("guide-registry.ts", "Calls from Leads come in by themselves", "Call a lead");
edit("guide-registry.ts", "In the Sales XRay phone app, tap Call on a lead. Once call recording is set up, the recording comes in after the call. Any other call, you add here.", manual);
for (const dashboard of ["dashboard/home-v2.tsx", "dashboard/classic/home-v2.tsx"]) {
  edit(dashboard, "Calls and recordings log themselves", "Keep calls and leads together");
  edit(dashboard, "Tap Call on a lead; we log it", "Tap Call on a lead and save the result");
}
edit("leads/phone-setup-words.ts", "Calls with your leads from the phone dialer show on the lead.", manual);
edit("leads/phone-setup-words.ts", "So every call is logged and the after-call answer is filled in for you.", manual);
edit("leads/phone-setup-words.ts", "So every call you make from Sales XRay is logged on the lead and the after-call answer is filled in for you.", manual);
edit("leads/phone-setup-words.ts", "to log your calls and show alerts", "to show alerts");
edit("capture-setup/permissions-rules.ts", "Logs your calls with leads on the lead. Other numbers stay on your phone.", manual);
edit("capture-setup/setup-walk-words.ts", "Each call with a lead is saved to that lead by itself. Your phone asks once: tap Allow.", manual);
edit("leads/phone-log-card.tsx", "Calls with your leads are logged", "Log calls from a lead");
edit("leads/phone-log-card.tsx", "Log work calls by themselves", "Calls with leads");
edit("leads/phone-setup-flow.tsx", "So your calls are logged and alerts arrive on time.", "So alerts arrive on time.");
edit("leads/phone-setup-words.ts", "Call a lead in one tap and log the call by itself.", "Tap Call to open the dialer.");
edit("leads/phone-setup-words.ts", "When you call a lead from Sales XRay, the app places the call and reads how long it lasted from your call history.", manual);
const policy = join(app, "policy-content.tsx");
const text = readFileSync(policy, "utf8");
const android = text.match(/title: "Android app: calls and recordings",\s+paragraphs: \[[\s\S]+?\],/);
if (!android) throw Error("Check Android help");
edit("policy-content.tsx", android[0], `title: "Android app: calling leads", paragraphs: ["${manual}"]`);

const sheet = "leads/lead-sheet.tsx";
edit(sheet, 'reportExpected={wrapDone.saved.call_mode === "phone"}', 'reportExpected={false}');
edit(sheet, "function talkSeconds(call: NativeCall): number | null {", `function isDial(call: NativeCall | null | undefined): boolean {
  return call?.confirmation === "dialer" || call?.confirmation === "lead_start";
}
function talkSeconds(call: NativeCall): number | null {
  if (isDial(call)) return null;`);
edit(sheet, '        {wrapUp\n          ? talk === "talked"', '        {isDial(heard) && talk !== "talked" ? "How did it go?" : wrapUp\n          ? talk === "talked"');
edit(sheet, '  "Call logged automatically from call history. Add notes (optional).";', '  "Add notes (optional).";');
edit(sheet, 'if (!found || silent || warning || askedFor.current === found.name) return;', 'if (!found || silent || warning || askedFor.current === found.name || inPhoneApp()) return;');

// ACTION_DIAL can be cancelled. No call write until the seller actually answers.
// Reuse the same command id on retries and send only the command ID.
edit(sheet, "if (company.ready) {", "if (!inPhoneApp() && company.ready) {", 2);
edit(sheet, 'company.ready ? " from the company number"', '!inPhoneApp() && company.ready ? " from the company number"');
edit(sheet, "if (logged.current !== key) {", "if (!isDial(call) && logged.current !== key) {", 2);
edit(sheet, "current = await beforeSave().catch", `current = await (heard && isDial(heard)
        ? logPhoneCall(heard.leadId, null, heard.appCallId)
        : beforeSave()).catch`);
edit(sheet, "const mistake = placed && onMistake ? onMistake : null;", "const mistake = !isDial(heard) && placed && onMistake ? onMistake : null;");
edit(sheet, "        mustAnswer\n          ? undefined", "        mustAnswer && !isDial(asked)\n          ? undefined");
edit(sheet, "              endQuestion(false);", `              if (asked && isDial(asked)) {
                void forgetCall(asked.leadId, asked.appCallId);
                answeredCallFor(holdAccount, asked.leadId);
              }
              endQuestion(false);`);
edit(sheet, 'const recordingFirst = detail?.call_mode === "phone" && !!phoneCall;', 'const recordingFirst = detail?.call_mode === "phone" && !!phoneCall && !isDial(phoneCall);');
edit(sheet, 'if (saved.call_mode === "phone" && phoneCall) {', 'if (saved.call_mode === "phone" && phoneCall && !isDial(phoneCall)) {');
edit(sheet, '              placed={phoneCall}', `              placed={phoneCall}
              onSkip={phoneCall && isDial(phoneCall) ? () => {
                void forgetCall(phoneCall.leadId, phoneCall.appCallId);
                setHeard(null);
                setBackFrom(null);
              } : undefined}`);

// The native store is durable and scoped. Don't use an unscoped web fallback on this phone.
edit(sheet, "      rememberAppCall(lead.lead_id);", "");
edit(sheet, `      rememberCall(lead.lead_id);
      callStep("fallback_tel", { mode: "browser" });
      window.location.href = \`tel:\${dialPhone(detail.phone)}\`;`, `      notify({ id: "dialer", tone: "error", title: "Couldn’t open the dialer", message: "Check your sign-in and try again." });`);
edit("leads/native-phone.ts", "  rememberDial(lead.leadId);", '  if (!callAccount) throw new Error("account_required");');
edit("leads/native-phone.ts", `    return parseCall(
      await ask("lastCall", { leadId, identity: callAccount }, 8_000),
    );`, `    const generation = callAccountGeneration;
    const call = parseCall(await ask("lastCall", { leadId, identity: callAccount }, 8_000));
    return generation === callAccountGeneration && call?.identity === callAccount ? call : null;`);
edit("shell/after-call-guard.tsx", "const account = answerAccount(workspace?.context ?? null);", `const account = workspace?.authenticated && workspace.confirmed !== false && workspace.status === "ready"
    ? answerAccount(workspace.context) : null;`);
edit("shell/after-call-guard.tsx", "      live = false;\n      stopCalls();", "      live = false;\n      setCallAccount(null);\n      stopCalls();");

edit("settings/privacy.tsx", "<AutoAnalysisPanel />", "");
edit("settings/settings-values.ts", "const recording = useRecording(signedIn);", "const recording = useRecording(false);");
edit("settings/sections.tsx", "<MicrophoneAccess row />", "");
for (const panel of ["CallUploads", "CaptureSetupPanel"])
  edit("settings/sections.tsx", "return <" + panel + " />;", `return <p className={styles.hint}>{"${manual}"}</p>;`);

// No setup banner, legacy permission wizard or upload retry notices on this device.
edit("leads/leads-page.tsx", "{inApp ? <PhoneSetupBar /> : null}", "");
edit("app-session.tsx", "<PhoneOnboarding />", "");
for (const gate of ["PermissionsGate", "CaptureSetupGate", "PhoneOnboarding"])
  edit("standalone-studio.tsx", "<" + gate + " />", "");
edit("shell/lightbox-shell.tsx", "<UploadsBlockedBanner />", "");
edit("shell/lightbox-shell.tsx", "<UploadReask accountKey={updatesContextKey} openLead={navigateEvent} />", "");
edit("settings/settings-hub.tsx", "<CompanyHistory />", '<p className={styles.heroLine}>{' + JSON.stringify(manual) + '}</p>');
edit("settings/settings-sections.ts", 'label: "Call uploads"', 'label: "Logging calls"');
edit("settings/settings-sections.ts", "Last upload, waiting and failed calls, recordings folder", "How to add a call to a lead");
edit("settings/settings-sections.ts", "The phone app and call recording", "The phone app and appearance");
edit("settings/settings-index.tsx", "recordings folder mobile data wifi failed", "add a call by hand");
edit("settings/settings-values.ts", `if (uploads !== undefined && phone !== undefined)
      now["call-uploads"] = uploadsWord(uploads, recording?.consent, phone);`, 'now["call-uploads"] = null;');
edit("call-ai/call-ai-client.ts", "Calls are saved and logged on the lead. No AI reads them.", "Save the call on the lead. No AI reads it.");

// A new dial can start inside the usual five-second grace period for a late report.
edit("leads/pending-answer.ts", "item.leadId === call.leadId && endedBefore(call.endedMs, item.at)",
  "item.leadId === call.leadId && call.startedMs <= item.at && endedBefore(call.endedMs, item.at)");
edit(sheet, "endedBefore(call.endedMs, answeredHere.at)", "call.startedMs <= answeredHere.at && endedBefore(call.endedMs, answeredHere.at)");

// A restored lead can mount against the cached company before its session is confirmed.
// Read the durable dial again after that confirmation. No lead data in the event.
edit("leads/native-phone.ts", `  if (callAccount !== account) callAccountGeneration++;
  callAccount = account;`, `  if (callAccount === account) return;
  callAccountGeneration++;
  callAccount = account;
  if (account) window.dispatchEvent(new Event("sx:dial-account-ready"));`);
edit(sheet, '    const stopResume = onPhoneSignal((event) => {\n      if (event === "resume") check();\n    });\n    return () => {\n      stop();',
  `    const stopResume = onPhoneSignal((event) => {
      if (event === "resume") check();
    });
    window.addEventListener("sx:dial-account-ready", check);
    return () => {
      window.removeEventListener("sx:dial-account-ready", check);
      stop();`);

// No client analytics, session replay, uploads, external setup or optional diagnostics in this export.
for (const component of ["TelemetryAuto", "ClarityGate", "TapReach", "UploadIndicator", "GetAppSheet", "LaunchKeeper"])
  edit("layout.tsx", "<" + component + " />", "");
edit("telemetry.ts", 'browser && process.env.NODE_ENV !== "test",', "false,");
edit("standalone-studio.tsx", "<StuckWatch />", "");
// The dialer always uses the limited company shell, even if a server enables extra areas.
edit("app-session.tsx", 'import { CompanyRedirect } from "./company-access";',
  'import { CompanyRedirect } from "./company-access";\nimport { CompanyWaiting } from "./shell/company-waiting";');
edit("app-session.tsx", `if (companyOnServer && !company)
    return <p role="status">Opening Sales XRay…</p>;`,
  'if (!company) return <CompanyWaiting label="Opening Sales XRay" />;');
// Only the empty outline may paint before the session is ready. Keep logout snapshots hidden.
edit("styles.css", "html[data-sx-wait-logout] body {",
  `html[data-sx-company]:not([data-sx-company-ready]):not([data-sx-wait-logout])
  body:not(:has(#app-update-title)) [data-company-waiting] {
  visibility: visible;
}

html[data-sx-wait-logout] body {`);
edit("company-access.tsx", "expanded: data.expanded_areas === true,", "expanded: false,");
edit("company-access.tsx", "if (!expanded) return companyScreen(path) !== null;",
  "if (!expanded || isCompanyApp()) return companyScreen(path) !== null;");
edit("company-access.tsx", 'import { companyScreen } from "./company-areas";',
  'import { isCompanyApp } from "./company-app";\nimport { companyScreen } from "./company-areas";');
edit("company-areas.ts", "  return Object.hasOwn(screens, route)",
  '  if (route === "/settings/team") return null;\n  return Object.hasOwn(screens, route)');
edit("shell/company-work.tsx", `    ...(can(access?.context?.role, "members.manage")
      ? [["Your team", "/settings/team"]]
      : []),`, "");
edit("shell/company-work.tsx", "      </aside>", `        <p className={css.item}>Usage analytics and crash reporting are off.</p>
      </aside>`);
edit(sheet, "call={after?.heard && !unanswered(after.heard) ? after.heard : null}", "call={null}");
edit("leads/wrap-up.tsx", "{asking && call ? <AfterCallRecording call={call} /> : null}", "");

// Android can complete Apple sign-in in the browser with the same app return as Google.
edit("account-auth.tsx", '(iPhoneApp && offered("apple"))', 'offered("apple")');
edit("account-auth.tsx", '{iPhoneApp && offered("apple") && providerWay("apple", false)}',
  '{offered("apple") && providerWay("apple", false)}');
for (const path of ["terms", "privacy"])
  edit("account-auth.tsx", 'href="https://app.authorityclosers.com/' + path + '"', 'href="/' + path + '"');
edit("deletion-help.tsx", `open Settings, then Delete account. If it isn’t
            there, as on the website, open Sign-in &amp; security first.`, "open Settings, then Delete account.");
edit("policy-content.tsx", '          href="/"', '          href="/dashboard"');
edit("policy-content.tsx", "open Settings, then Delete account, and type DELETE to confirm. If Delete account is not there, as on the website, open Sign-in & security first.",
  "open Settings, then Delete account, and type DELETE to confirm.");
edit("policy-content.tsx", "<PolicyFooter />", "");
// Keep the general service notice distinct from this build's settings.
edit("policy-content.tsx", 'title: "Usage analytics",', `title: "Usage analytics in this version",
      paragraphs: ["Usage analytics and crash reporting are off in this version."],
    },
    {
      title: "How analytics work where available",`);
edit(home, '{can(ctx.role, "members.manage") && (', '{!limited && can(ctx.role, "members.manage") && (');

// A manual entry opens over an existing lead. Android Back cancels that
// unsaved entry first, without popping the lead's own history entry.
edit(sheet, "  const outcomeEl = detail ? (", `  useBackClose(!!byHand && wrapping && !answering, () => {
    endQuestion(false);
    setBackFrom(null);
    setLogging(null);
    setLoggedFor(leadId);
  });

  const outcomeEl = detail ? (`);

// Capture the confirmed seller before the server ends the session. Only a successful
// deletion restarts through the phone's preparation page, after outstanding writes.
edit("leads/native-phone.ts", "export async function forgetCall(", `export function accountClosed(person: string, ready = false) {
  return ask("accountClosed", { person, ready }, 5000);
}

export async function forgetCall(`);
edit("account-delete.tsx", 'import { forgetPerson } from "./shell/forget-device";', `import { forgetPerson } from "./shell/forget-device";
import { accountClosed } from "./leads/native-phone";
import { forgetTyped } from "./leads/typed-text";
import { writesMirrored } from "./sync/write-queue";
import { useWorkspaceAccess } from "./workspace-access";`);
edit("account-delete.tsx", "  const [typed, setTyped]", `  const access = useWorkspaceAccess();
  const person = access?.authenticated && access.confirmed !== false ? access.context?.personId : null;
  const [typed, setTyped]`);
edit("account-delete.tsx", 'if (step.state !== "ready" || sending) return;', 'if (step.state !== "ready" || sending || !person) return;');
edit("account-delete.tsx", 'disabled={!matches || sending}', 'disabled={!matches || sending || !person}');
edit("account-delete.tsx", "      if (response.ok) {", "      if (response.ok && (await response.clone().json()).closed === true) {");
edit("account-delete.tsx", "        leaveIPhone();", "");
edit("account-delete.tsx", "          Within 2 days we delete:", "          Locked items from older versions stay on this phone until you remove the app. Within 2 days we delete:");
edit("account-delete.tsx", "        await forgetPerson();", `        const marked = accountClosed(person).then(() => true, () => false);
        // An interrupted bridge request is retried by the next preparation.
        try { window.localStorage.setItem("sx-company-close:" + person, "1"); } catch {}
        leaveIPhone();
        forgetTyped();
        await Promise.race([
          Promise.allSettled([forgetPerson(), writesMirrored()]),
          new Promise<void>(resolve => window.setTimeout(resolve, 5000)),
        ]);
        if (await marked && await accountClosed(person, true).then(() => true, () => false)) return;`);

// This export uses the contact page for help. Neither shell loads the report
// sheet (including shake, attachments and queued sends).
const work = "shell/company-work.tsx";
const shell = "shell/lightbox-shell.tsx";
edit(work, 'import { openBugReport, useReportWaiting } from "../bug-report/open";', "");
edit(work, `const BugReportHost = late(() =>
  import("../bug-report/bug-report-sheet").then((m) => m.BugReportHost),
);`, "");
edit(work, `        <div className={css.item}>
          <button
            type="button"
            className={css.row}
            data-sx-feature="company_report_problem"
            onClick={() => openBugReport()}
          >
            <strong className={css.info}>Report a problem</strong>
            <ChevronRight aria-hidden />
          </button>
        </div>`, "");
edit(work, `  // Loaded with the first report, and kept for the rest of the visit.
  const reportAsked = useReportWaiting();
  const [reporter, setReporter] = useState(false);
  if (reportAsked && !reporter) setReporter(true);`, "");
edit(work, "      {reporter && <BugReportHost />}", "");
edit(shell, 'import { useReportWaiting } from "../bug-report/open";', "");
edit(shell, `const BugReportHost = late(() =>
  import("../bug-report/bug-report-sheet").then(
    (module) => module.BugReportHost,
  ),
);
const FeedbackHost = late(() =>
  import("../feedback/feedback-prompt").then((module) => module.FeedbackHost),
);`, "");
edit(shell, `  // Report a problem before the reporter loaded: load it now.
  const reportWaiting = useReportWaiting();`, "");
edit(shell, "      {guest || !(quiet || reportWaiting) ? null : <BugReportHost />}", "");
edit(shell, "          <FeedbackHost />", "");
edit("notice-center.tsx", "  useEffect(() => installReportShortcut(), []);", "");

// The shared test runs unchanged before adaptation. Check the phone's Settings
// separately, including the old event, a reconnect and a keyboard shortcut.
const settingsTest = "shell/company-work.test.tsx";
const reportTest = readFileSync(join(app, settingsTest), "utf8")
  .match(/it\("sends a problem report from Settings",[^]*?\n\}\);/)?.[0];
if (!reportTest?.includes("expect(sent).toHaveLength(1)")) throw Error("Check Settings test");
edit(settingsTest, reportTest, `it("offers help without opening a report", async () => {
  const media = vi.fn();
  const devices = Object.getOwnPropertyDescriptor(navigator, "mediaDevices");
  Object.defineProperty(navigator, "mediaDevices", { configurable: true,
    value: { getUserMedia: media, getDisplayMedia: media } });
  try {
    await show("settings");
    await act(async () => {
      window.dispatchEvent(new CustomEvent("sales-xray:report-problem"));
      window.dispatchEvent(new KeyboardEvent("keydown", { ctrlKey: true, key: "b" }));
      window.dispatchEvent(new Event("online"));
      await vi.dynamicImportSettled();
    });
    expect(host.textContent).toContain("Help and contact");
    expect(host.textContent).not.toMatch(/Report a problem|screenshot|voice note/i);
    expect(document.querySelector("dialog[open], input[type=file], [data-sx-feature=company_report_problem]")).toBeNull();
    expect(media).not.toHaveBeenCalled();
  } finally {
    if (devices) Object.defineProperty(navigator, "mediaDevices", devices);
    else Reflect.deleteProperty(navigator, "mediaDevices");
  }
  expect(get.mock.calls.some(([url]) => String(url).includes("/bug-reports"))).toBe(false);
});`);

// The same confirmed company session that owns the call question owns this
// native prompt. No file metadata is returned to the page.
edit("leads/native-phone.ts", "export function accountClosed(", `export function localPage(identity: string) {
  void ask("localPage", { identity }).catch(() => undefined);
}

export function accountClosed(`);
const guard = "shell/after-call-guard.tsx";
edit(guard, "  readPendingCalls,", "  readPendingCalls,\n  localPage,");
edit(guard, "    const stopCalls = onPhoneCall(take);", `    let shown = false;
    let timer = 0;
    const ready = () => !callToAnswer(account) && !document.querySelector("[data-after-call]");
    const checkLocal = () => {
      if (!ready()) {
        window.clearTimeout(timer);
        timer = 0;
        if (shown) localPage("");
        shown = false;
      } else if (!shown && !timer) {
        timer = window.setTimeout(() => {
          timer = 0;
          if (live && ready() && document.visibilityState === "visible") {
            shown = true;
            localPage(account);
          }
        }, 500);
      }
    };
    const observer = new MutationObserver(checkLocal);
    observer.observe(document.body, { childList: true, subtree: true });
    window.addEventListener(PENDING_ANSWER_EVENT, checkLocal);
    document.addEventListener("visibilitychange", checkLocal);
    checkLocal();
    const stopCalls = onPhoneCall(take);`);
edit(guard, "      setCallAccount(null);", `      observer.disconnect();
      window.clearTimeout(timer);
      window.removeEventListener(PENDING_ANSWER_EVENT, checkLocal);
      document.removeEventListener("visibilitychange", checkLocal);
      localPage("");
      setCallAccount(null);`);

// Use the same alert lifecycle for confirmed company sessions as the main shell.
edit(work, 'import { AfterCallGuard } from "./after-call-guard";', `import { AfterCallGuard } from "./after-call-guard";
import { PushKeeper } from "./push-keeper";`);
edit(work, "      <AfterCallGuard", `      <PushKeeper accountKey={key} />
      <AfterCallGuard`);
edit("leads/native-phone.ts", "export async function pushStatus()", `export function clearOfflineSession() {
  return ask("clearOfflineSession", {}, 3000);
}

export function pushReset() {
  return ask("pushReset", {}, 3000).catch(() => undefined);
}

export async function pushStatus()`);
edit("account-navigation.tsx", 'import { forgetTyped } from "./leads/typed-text";', `import { closeDocument } from "./last-access";
import { clearOfflineSession, pushReset } from "./leads/native-phone";`);
edit("account-navigation.tsx", "  await forgetPerson();", "  await Promise.all([flushed, forgetPerson(), pushReset()]);");

// The page can open before either store was prepared. Apply the same rules to
// both queue readers, including a mirror that becomes readable after startup.
const queue = "sync/write-queue.ts";
// The server layout reads LAST_ACCESS_KEY. Keep the queue hook on the client.
edit(queue, "/**\n * A seller's changes", '"use client";\n\n/**\n * A seller\'s changes');
edit(queue, '"sx-writes:v1"', '"sx-company-writes:v1"');
edit(queue, '"sx-writes"', '"sx-company-writes"');
edit(queue, "function items(): QueuedWrite[] {", String.raw`function companyBody(url: string, body: RequestInit["body"]): RequestInit["body"] | false {
  let path;
  try { path = decodeURIComponent(new URL(url, window.location.href).pathname); }
  catch { return false; }
  if (/\/phone-log(?:\/|$)/.test(path)) return false;
  if (!/\/calls\/phone\/*$/.test(path)) return body;
  const parsed = parseBody(body);
  if (!parsed) return false;
  delete parsed.duration_seconds;
  return JSON.stringify(parsed);
}

function companyWrites(values: unknown[]): QueuedWrite[] {
  const closed = (window as Window & { sxClosedPerson?: string }).sxClosedPerson?.split(",");
  return values.filter(isWrite).flatMap(item => {
    if (!/^[^:\s]+:[^:\s]+$/.test(item.identity) || closed?.includes(item.identity.split(":")[0])) return [];
    try { if (window.localStorage.getItem("sx-company-close:" + item.identity.split(":")[0])) return []; }
    catch { /* The native list is also enforced when storage is unavailable. */ }
    const body = companyBody(item.url, item.body);
    return typeof body === "string" ? [{ ...item, body }] : [];
  });
}

function items(): QueuedWrite[] {`);
edit(queue, "  const label = writeLabel(method, url);", `  if (stopped) throw Error("Session ended");
  const safeBody = companyBody(url, init.body);
  if (safeBody === false) throw new Error("Unsupported request");
  init = { ...init, body: safeBody };
  const label = writeLabel(method, url);`);
edit(queue, "parsed.filter(isWrite)", "companyWrites(parsed)");
edit(queue, "value.filter(isWrite)", "companyWrites(value)");
edit(queue, "        if (!item || item.state !== \"waiting\") continue;",
  '        if (!item || item.identity !== who || item.state !== "waiting") continue;');


// A confirmed account sets the namespace in memory, even at storage quota.
// No separate owner marker can be inherited by a later login.
const typed = "leads/typed-text.ts";
const oldTyped = readFileSync(join(app, typed), "utf8");
if (!oldTyped.includes('const OWNER = "sx:typed-by"')) throw Error("Check text ownership");
edit(typed, oldTyped, `let scope = "";
export function claimTyped(person?: string | null, company?: string | null) {
  scope = person && company && !person.includes(":") && !company.includes(":")
    ? "sx-company:" + person + ":" + company + ":" : "";
}
export function typedKey(kind: string, account?: string) {
  if (account !== undefined) {
    const [company, person, extra] = account.split(":");
    if (!company || !person || extra !== undefined) throw Error("Invalid call account");
    return "sx-company:" + person + ":" + company + ":" + kind;
  }
  if (!scope) throw Error("No confirmed company");
  return scope + kind;
}
export function forgetTyped() {
  const current = scope;
  scope = "";
  if (!current) return;
  try {
    for (const key of Object.keys(window.localStorage))
      if (key.startsWith(current)) window.localStorage.removeItem(key);
  } catch {}
}
`);
edit("last-access.ts", "export function forgetAccess(): void {", "export function forgetAccess(): void {\n  if (!leaving) claimTyped(null);");
function scoped(path, name, original, kind, count) {
  const from = path.startsWith("shell/") ? "../../leads/typed-text" : "./typed-text";
  const source = readFileSync(join(app, path), "utf8");
  const declaration = 'const ' + name + ' = "' + original + '";';
  const uses = new RegExp("\\b" + name + "\\b", "g");
  if (!source.includes(declaration) || source.match(uses)?.length !== count + 1)
    throw Error("Check storage in " + path + " " + name);
  const imported = source.includes("import { typedKey }") ? "" : 'import { typedKey } from "' + from + '";';
  edit(path, source, source.replace(declaration, imported).replace(uses, 'typedKey("' + kind + '")'));
}
scoped("leads/drafts.ts", "DRAFTS", "sx-draft:", "draft:", 3);
scoped("leads/add-task-sheet.tsx", "TITLES_KEY", "sx:task-titles", "titles", 2);
scoped("leads/after-call-draft.ts", "KEY", "sx-after-call-state:v1", "picks", 3);
scoped("leads/pending-answer.ts", "KEY", "sx-after-call-pending", "question", 2);
// The call already carries its confirmed company:person identity. Its answer
// can arrive before the rest of the page restores its active draft scope.
edit("leads/pending-answer.ts", 'getItem(typedKey("question"))', 'getItem(typedKey("question", account))');
edit("leads/pending-answer.ts", 'setItem(typedKey("question"),', 'setItem(typedKey("question", store.account),');
scoped("leads/pending-answer.ts", "DIAL_KEY", "sx-after-call-dialled", "dialled", 3);
scoped("leads/pending-answer.ts", "SHUT_KEY", "sx-after-call-shut", "shut", 3);
scoped("leads/leads-client.ts", "PENDING_CALL", "sx-leads-pending-call", "pending", 4);
scoped(sheet, "APP_CALL", "sx-leads-app-call", "start", 7);
scoped(sheet, "ASKED_CALLS", "sx-leads-asked-calls", "asked", 2);
scoped("shell/calm/recents.ts", "STORAGE_KEY", "sx.recents", "recents", 2);

// Other chunks included by the common export cannot open previous stores either.
for (const [path, name] of [
  ["bug-report/outbox.ts","sx-outbox"], ["chats/outbox.ts","sx.chats.out:"],
  ["review-fixture/chats/chats-preview.tsx","sx.chats.out:"],
  ["capture-source.ts","sx.capture:"], ["capture-setup/capture-setup-rules.ts","sx-recordings-later:"],
  ["capture-setup/capture-setup-rules.ts","sx-capture-setup:"],
  ["capture-setup/recording-check.tsx","sx.recordingLine.today"], ["capture-setup/fix-recording-link.ts","sx-fix-recording"],
  [sheet,"sx.recording-terms."], ["leads/list-cache-slot.ts","sx:leads-cache:v1"],
  ["leads/phone-onboarding.tsx","sx-phone-onboarded"],
]) edit(path, name, "sx-company-" + name.slice(3), name === "sx-phone-onboarded" ? 2 : 1);

// A document belongs to a single confirmed session. Retire the whole page,
// including notices outside the session tree, before another account can paint.
const studio = "standalone-studio.tsx";
const navigation = "account-navigation.tsx";
edit("last-access.ts", 'import { claimTyped } from "./leads/typed-text";', `import { claimTyped } from "./leads/typed-text";
import { stopWrites, finishWrites } from "./sync/write-queue";

let confirmed: string | null = null;
let leaving: Promise<void> | undefined;

export function closeDocument() {
  if (!leaving) {
    document.documentElement.setAttribute("data-sx-wait-logout", "");
    document.body.inert = true;
    window.dispatchEvent(new Event("sx:flush-drafts"));
    stopWrites();
    leaving = finishWrites().finally(() => {
      claimTyped(null);
      forgetAccess();
    });
  }
  return leaving;
}

export function replaceDocument(path = "/login/") {
  if (!leaving) void closeDocument().finally(() => window.location.replace(path));
}

export function sameDocument(next: { person_id: string; session_id: string; selected_tenant_id: string | null } | null) {
  if (leaving) return false;
  const key = next && JSON.stringify([next.person_id, next.session_id, next.selected_tenant_id]);
  if (confirmed && key !== confirmed) {
    replaceDocument(next ? "/dashboard/" : "/login/");
    return false;
  }
  confirmed = key;
  return true;
}`);
edit(studio, 'import { WriteSync } from "./sync/write-sync";', `import { WriteSync } from "./sync/write-sync";
import { sameDocument, replaceDocument } from "./last-access";`);
edit(studio, "        setFailures(0);", "        if (company && !sameDocument(read)) return;\n        setFailures(0);");
edit(studio, "          if (problem instanceof WorkspaceRefused) {", `          if (problem instanceof WorkspaceRefused) {
            if (company && !sameDocument(null)) return;`);
edit(studio, `      if (company) {
        void forgetPerson();
        setView({ kind: "loading" });
      }`, `      if (company) {
        heard = true;
        replaceDocument();
        void forgetPerson();
        return;
      }`);
// A bare 401 on a feature may mean that feature alone. Check the session
// once without recursing through the fetch wrapper or looping at sign-in.
edit("workspace-left.ts", "  const original = globalThis.fetch;", `  const original = globalThis.fetch;
    let checking: Promise<Response> | undefined;`);
edit("workspace-left.ts", `        const left =
          isCompanyApp() &&
          response.status === 401 &&
          response.headers.get("x-sx-session-ended") === "1"
            ? { tenantId: "", name: null }
            : leftWorkspace(response);`, `        let left = leftWorkspace(response);
        if (listeners.size && isCompanyApp() && response.status === 401) {
          const path = new URL(response.url || String(request[0]), location.href).pathname;
          if (response.headers.get("x-sx-session-ended") === "1" || path === "/v1/me/workspaces") {
            left = { tenantId: "", name: null };
          } else {
            checking ??= original("/v1/me/workspaces", { cache: "no-store", redirect: "error",
              credentials: "same-origin", signal: AbortSignal.timeout(5000) })
              .finally(() => { checking = undefined; });
            if ((await checking).status === 401) left = { tenantId: "", name: null };
          }
        }`);
edit(studio, '        rememberAccess({ ...choices, selected_tenant_id: tenantId });\n        window.location.replace(new URL("/leads", window.location.origin).href);',
  '        replaceDocument("/leads");');
edit(studio, "  const switched = (tenantId: string) => {", `  const switched = (tenantId: string) => {
    if (company) return replaceDocument("/dashboard/");`);
edit("company-access.tsx", 'import { dropEarlyReads } from "./early-reads";',
  'import { dropEarlyReads } from "./early-reads";\nimport { replaceDocument } from "./last-access";');
edit("company-access.tsx", 'window.location.replace(new URL("/leads", window.location.origin).href);',
  'replaceDocument("/leads");');
edit(navigation, `  // Drafts, half-filled answers and what was opened last.
  forgetTyped();`, `  // Keep scoped drafts and open questions for their owner.
  const flushed = closeDocument();`);
edit(navigation, "  deferLogout();", "  void closeDocument();\n  deferLogout();");
edit(navigation, "    await clearDevice();\n  } finally {", `    const clearing = clearDevice();
    // forgetPerson releases the access cache before its first await.
    deferLogout();
    // The phone ends the session before the signed-out page opens.
    try { await clearOfflineSession(); }
    catch {
      const retry = document.createElement("button");
      retry.textContent = "Sign out could not finish. Try again";
      retry.style.cssText = "position:fixed;top:40%;left:16px;right:16px;padding:16px;z-index:2147483647";
      retry.onclick = () => {
        retry.remove();
        void requestSalesXrayLogout(null, false, true).then(finishLogout, () => leaveOffline(null, false));
      };
      document.documentElement.append(retry);
      return;
    }
    await clearing;
    window.location.replace("/login/");
  } finally {`);
// The closing document has already decided. Its upload no longer asks to stay.
edit("hooks/upload-session.tsx", "  private readonly confirmLeave = (event: BeforeUnloadEvent) => {",
  "  private readonly confirmLeave = (event: BeforeUnloadEvent) => {\n    if (document.body.inert) return;");
// Retry after clearing the cache. A fresh window cannot see a memory-only
// marker, so expire the session on this origin if the second write fails.
edit("company-signout.ts", "    memoryOnly = false;", '    memoryOnly = localStorage.getItem(PENDING_LOGOUT) !== "1";');
edit("company-signout.ts", "  window.dispatchEvent(new Event(changed));",
  "  if (memoryOnly) window.name = PENDING_LOGOUT;\n  return !memoryOnly;");
edit("company-signout.ts", "export function pendingLogout() {", `export function pendingLogout() {
  if (window.name === PENDING_LOGOUT) return true;`);
edit("company-signout.ts", "export function finishLogout() {", `export function finishLogout() {
  if (window.name === PENDING_LOGOUT) window.name = "";`);
edit(queue, "export function setWriteIdentity(next: string | null) {", `let stopped = false;
export function stopWrites() {
  stopped = true;
  identity = null;
  emit();
}

export function setWriteIdentity(next: string | null) {
  if (stopped) return;`);
edit(queue, "  if (!item || item.identity !== identity) return false;",
  "  if (switching || !item || item.identity !== identity) return false;");
edit(queue, "  const again = JSON.stringify(dueByNow(item, body));", `  if (switching || identity !== item.identity || !items().includes(item)) return false;
  const again = JSON.stringify(dueByNow(item, body));`);
edit(queue, "export function discardWrite(id: string) {", `export function discardWrite(id: string) {
  if (switching || !identity || items().find(row => row.id === id)?.identity !== identity) return;`);

// Once the editor is hidden, a rejected change needs a review card.
edit(queue, '  remove(id);\n  return { kind: "refused", response };',
  '  if (stopped) update(id, old => ({ ...old, state: "check", status: response.status }));\n  else remove(id);\n  return { kind: "refused", response };');
edit(queue, "        if (awaited.has(item.id)) {", "        if (!stopped && awaited.has(item.id)) {");

// Capture the fully scoped key in the editor's closure. A late response may
// finish its own draft only while that exact editor still owns the words.
const drafts = "leads/drafts.ts";
edit(drafts, "export function keepDraft(key: string, text: string) {", `export function draftAddress(key: string) {
  try { return typedKey("draft:") + key; } catch { return null; }
}

export function keepDraft(key: string, text: string, address = draftAddress(key)) {
  if (!address || address !== draftAddress(key)) return;`);
for (const action of ["setItem", "removeItem"])
  edit(drafts, 'localStorage.' + action + '(typedKey("draft:") + key', 'localStorage.' + action + '(address');
edit(sheet, "import { keepDraft, readDraft, wordsLeft }", "import { draftAddress, keepDraft, readDraft, wordsLeft }");
edit(sheet, '  const latest = useRef(note);', `  const latest = useRef(note);
  const address = draftAddress(\`note:\${leadId}\`);`);
edit(sheet, 'keepDraft(`note:${leadId}`, text);', 'keepDraft(`note:${leadId}`, text, address);');
edit(sheet, '  const draftKey = `after-call:${detail.lead.lead_id}`;', `  const draftKey = \`after-call:\${detail.lead.lead_id}\`;
  const address = draftAddress(draftKey);`);
edit(sheet, 'keepDraft(draftKey, text);', 'keepDraft(draftKey, text, address);');
edit(sheet, 'keepDraft(draftKey, "");', 'keepDraft(draftKey, "", address);', 2);
edit(sheet, "  // Saved, queued or skipped: nothing more to keep for this call.", `  useEffect(() => {
    const flush = () => {
      keepNow.current?.();
      keepNow.current = null;
    };
    window.addEventListener("sx:flush-drafts", flush);
    return () => window.removeEventListener("sx:flush-drafts", flush);
  }, []);`);

// A corrected entry can follow a refusal. Its command stays stable
// for the server, but a receipt closes only the removed local attempt.
edit(queue, "  id: string;\n  identity: string;", "  id: string;\n  localAttempt?: string;\n  identity: string;");
edit(queue, "      id,\n      identity: who,", `      id,
      localAttempt: twin ? twin.localAttempt : crypto.randomUUID(),
      identity: who,`);
edit(queue, "function rememberClosed(id: string) {", `function receiptKey(row: QueuedWrite) {
  return row.localAttempt ? row.id + ":" + row.localAttempt : row.id;
}

function rememberClosed(id: string) {`);

// A replay answer applies only to the local attempt that was sent.
edit(queue, "        let reply: { response: Response; text: string | null };", `        const replaced = () => items().some(row => row.id === item.id && row.localAttempt !== item.localAttempt);
        let reply: { response: Response; text: string | null };`);
edit(queue, "          later(item.id, 0);\n          break;", "          if (!replaced()) later(item.id, 0);\n          break;");
edit(queue, "        const { response } = reply;\n", `        const { response } = reply;
        if (replaced()) {
          if (keepFor(response.status)) break;
          continue;
        }
`);

// Merge under the same strict transaction as the replacement. An aborted
// startup read gives this document no authority to erase an unseen command.
edit(queue, "write(list: QueuedWrite[]): Promise<void>;", "write(list: QueuedWrite[]): Promise<boolean | void>;");
edit(queue, "  return mirrorDb;", `  const opening = mirrorDb;
  const db = await opening;
  if (!db && mirrorDb === opening) mirrorDb = null;
  return db;`);
edit(queue, "function openMirror():", "async function openMirror():");
edit(queue, `        const request = db
          .transaction(MIRROR_STORE, "readonly")
          .objectStore(MIRROR_STORE)
          .get(MIRROR_KEY);`, `        const store = db.transaction(MIRROR_STORE, "readonly").objectStore(MIRROR_STORE);
        const receipts = store.get("closed");
        const request = store.get(MIRROR_KEY);`);
edit(queue, "          const value: unknown = request.result;", `          if (!readReceipts(receipts.result)) return resolve(null);
          const value: unknown = request.result;`);
edit(queue, "resolve(Array.isArray(value) ? companyWrites(value) : null);",
  "resolve(value === undefined ? [] : Array.isArray(value) ? companyWrites(value) : null);");
edit(queue, `    if (!db) return;
    await new Promise<void>((resolve) => {
      try {
        const tx = db.transaction(MIRROR_STORE, "readwrite", {
          durability: "strict",
        });
        tx.objectStore(MIRROR_STORE).put(list, MIRROR_KEY);
        tx.oncomplete = () => resolve();
        tx.onerror = () => resolve();
        tx.onabort = () => resolve();
      } catch {
        resolve();
      }
    });`, `    if (!db) return false;
    return new Promise<boolean>((resolve) => {
      try {
        const tx = db.transaction(MIRROR_STORE, "readwrite", { durability: "strict" });
        const store = tx.objectStore(MIRROR_STORE);
        const receipts = store.get("closed");
        const read = store.get(MIRROR_KEY);
        read.onsuccess = () => {
          try {
            const value: unknown = read.result;
            if (value !== undefined && !Array.isArray(value)) return tx.abort();
            if (!readReceipts(receipts.result)) return tx.abort();
            const known = new Set(list.filter(row => !removed.has(receiptKey(row))).map(row => row.id));
            const missing = companyWrites(value ?? []).filter(row => !known.has(row.id));
            store.put([...missing, ...list].filter(row => !removed.has(receiptKey(row))), MIRROR_KEY);
            store.put([...removed], "closed");
          } catch { tx.abort(); }
        };
        tx.oncomplete = () => resolve(true);
        tx.onabort = tx.onerror = () => resolve(false);
      } catch { resolve(false); }
    });`);
edit(queue, "let mirrored: Promise<void> = Promise.resolve();", `let mirrored: Promise<void> = Promise.resolve();
let committed = Promise.resolve(false);
const removed = new Map<string, number>();
function readReceipts(value: unknown) {
  if (value !== undefined && !Array.isArray(value)) return false;
  for (const pair of value ?? []) {
    if (!Array.isArray(pair) || typeof pair[0] !== "string" || !Number.isFinite(pair[1])) return false;
    removed.set(pair[0], pair[1]);
  }
  for (const [id, at] of closedIds()) removed.set(id, at);
  return true;
}`);
edit(queue, "  mirrored = mirrored.then(() => target.write(list)).catch(() => undefined);", `  committed = mirrored.then(async () => {
    for (let attempt = 0; attempt < 2; attempt++) {
      try {
        if (await target.write(list) === true) {
          if (!storageOk && cache === list) {
            storageOk = true;
            emit();
          }
          return true;
        }
      } catch { /* Retry with a new read transaction. */ }
    }
    return false;
  });
  mirrored = committed.then(() => undefined);`);
edit(queue, "    copy = await mirror.read();", "    copy = await mirror.read() ?? await mirror.read();");
edit(queue, "(item) => !known.has(item.id) && !closed.has(item.id),",
  "(item) => !known.has(item.id) && !removed.has(receiptKey(item)) && !closed.has(receiptKey(item)),");
edit(queue, "  if (!copy?.length) return;\n  const mine = items();", `  readReceipts(undefined);
  const mine = items().filter(row => !removed.has(receiptKey(row)));
  if (mine.length !== items().length) store(mine);
  if (!copy?.length) return;`);
edit(queue, "  rememberClosed(id);\n  remove(id);", "  remove(id);");
edit(queue, "function remove(id: string) {", `function remove(id: string) {
  const row = items().find(item => item.id === id);
  if (!row) return;
  const key = receiptKey(row);
  removed.set(key, Date.now());
  rememberClosed(key);`);

// The pending command may outlive this page. Only release the editor after
// one of its two copies has actually succeeded.
edit(queue, "  const id = twin?.id ?? command;", `  const id = twin?.id ?? command;
  if (items().some(row => row.id === id && row.identity !== who)) throw Error("Command already used");`);
edit(queue, "  const kept = store([", "  const local = store([");
edit(queue, "  // An earlier change to this lead still waits here: they go in their order,", `  const kept = local || await Promise.race([
    committed,
    new Promise<boolean>(resolve => window.setTimeout(() => resolve(false), 2000)),
  ]);
  if (!kept || stopped || identity !== who) return { kind: "kept", onDevice: kept };
  // An earlier change to this lead still waits here: they go in their order,`);
edit("leads/leads-client.ts", `          sent.onDevice ? KEPT_MESSAGE : HELD_MESSAGE,
          0,
          true,`, `          sent.onDevice ? KEPT_MESSAGE : HELD_MESSAGE,
          0,
          sent.onDevice,`);
edit("sync/write-sync.tsx", "    if (waiting > 0) {", `    if (storageFull) {
      shown.current = 0;
      dismissNotice(WAITING_NOTICE);
      return;
    }
    if (waiting > 0) {`);
edit("sync/write-sync.tsx", "[waiting, sending, signIn, check.length, failed]", "[waiting, sending, signIn, check.length, failed, storageFull]");
edit(sheet, "      if (reason instanceof LeadsError && reason.kept) {", `      if (reason instanceof LeadsError && reason.message === HELD_MESSAGE) return;
      if (reason instanceof LeadsError && reason.kept) {`);
edit(sheet, "      // Kept on this phone: the write queue holds the answer and its note now,", `      if (failure instanceof LeadsError && failure.message === HELD_MESSAGE) {
        quick?.fallback();
        return;
      }
      // Kept on this phone: the write queue holds the answer and its note now,`);

// While the editor still shows the words, a second tap retries the same
// command. Release that editor once, even if the first request is still out
// when this document closes.
edit(queue, "let stopped = false;", `let stopped = false;
type Editor = {
  id: string; address: string; saved: () => void; rescue: () => boolean;
  queued: boolean; held: boolean;
};
const editors = new Map<string, Editor>();
const volatile = new Set<string>();

export function startEdit(address: string | null, saved: () => void, rescue: () => boolean) {
  if (stopped) return null;
  if (address && editors.has(address)) {
    if (editors.get(address)?.held) void retryStorage();
    return null;
  }
  const edit: Editor = { address: address ?? "", id: crypto.randomUUID(), saved, rescue, queued:false, held:false };
  if (address) editors.set(address, edit);
  return { command:edit.id, finish() {
    if (!edit.held && !stopped && editors.get(edit.address) === edit) editors.delete(edit.address);
  }};
}

function releaseEditors() {
  for (const edit of editors.values()) {
    if (!(stopped || edit.held) || !edit.queued || volatile.has(edit.id)) continue;
    editors.delete(edit.address);
    edit.saved();
  }
}

function stored(rows: readonly QueuedWrite[]) {
  for (const row of rows) volatile.delete(row.id);
  releaseEditors();
}

export async function finishWrites() {
  const pause = (ms: number) => new Promise<void>(resolve => window.setTimeout(resolve, ms));
  const started = performance.now();
  releaseEditors();
  await Promise.race([writesMirrored(), pause(1000)]);
  if (!volatile.size) return;
  const line = document.createElement("p");
  line.setAttribute("role", "status");
  line.textContent = "Saving your changes…";
  document.documentElement.append(line);
  while (volatile.size && performance.now() - started < 8000) {
    store(items());
    if (volatile.size) await pause(250);
  }
  if (!volatile.size) return;
  const safe = [...volatile].map(id => {
    const edit = [...editors.values()].find(item => item.id === id);
    return edit?.rescue() === true;
  }).every(Boolean);
  if (!safe) {
    line.textContent = "Some changes couldn’t be saved on this phone.";
    await pause(Math.max(0, 10000 - (performance.now() - started)));
  }
}`);
edit(queue, "  const local = store([", `  const editor = [...editors.values()].find(entry => entry.id === command);
  if (editor) {
    editor.id = id;
    editor.queued = true;
  }
  volatile.add(id);
  const local = store([`);
edit(queue, "  storageOk = kept;", `  if (kept) stored(next);
  storageOk = kept || !volatile.size;`);
edit(queue, "          if (!storageOk && cache === list) {", `          stored(list);
          if (!storageOk && !volatile.size) {`);
edit(queue, "  if (!kept || stopped || identity !== who)", `  if (!kept && editor) {
    editor.held = true;
    releaseEditors();
  }
  if (!kept || stopped || identity !== who)`);
edit(queue, "  removed.set(key, Date.now());", `  volatile.delete(id);
  removed.set(key, Date.now());`);
edit(queue, "          if (awaited.has(item.id)) awaited.set(item.id, response);", `          stored([item]);
          if (awaited.has(item.id)) awaited.set(item.id, response);`);
edit(queue, "  cache = null;\n  snapshot = null;", `  cache = null;
  stopped = false;
  editors.clear();
  volatile.clear();
  removed.clear();
  snapshot = null;`);

edit(drafts, "export function draftAddress(", `export function rescueDraft(address: string | null, text: string) {
  if (!address || !text.trim()) return false;
  try {
    if (localStorage.getItem(address) !== text) localStorage.setItem(address, text);
    return localStorage.getItem(address) === text;
  } catch { return false; }
}

export function draftAddress(`);
edit(sheet, "import { draftAddress, keepDraft", "import { draftAddress, rescueDraft, keepDraft");
edit(sheet, "import { unsentWrites, useWrites }", "import { startEdit, unsentWrites, useWrites }");
edit(sheet, "    if (!filled || saving || busy.current) return;", `    if (!filled || saving || busy.current) return;
    if (!latest.current.trim()) return;
    const edit = startEdit(address,
      () => setNote(wordsLeft(latest.current, note)),
      () => rescueDraft(address, latest.current));
    if (!edit) return;`);
edit(sheet, "      onSaved(await addNote(leadId, note.trim()));", "      onSaved(await addNote(leadId, note.trim(), edit.command));");
edit(sheet, `      busy.current = false;
      setSaving(false);
    }
  };

  return (
    <div className={styles.noteBox}`, `      edit.finish();
      busy.current = false;
      setSaving(false);
    }
  };

  return (
    <div className={styles.noteBox}`);

// Share the same completion path for an immediate and a later local save.
const leadSource = readFileSync(join(app, sheet), "utf8");
const answerBlock = leadSource.match(/      if \(failure instanceof LeadsError && failure.kept && current\) \{\n([^]*?)\n      \}\n      quick\?\.fallback\(\);/);
if (!answerBlock?.[1].includes("answeredCallFor(keepIdentity, leadId)")) throw Error("Check saved answer");
edit(sheet, answerBlock[0], `      if (failure instanceof LeadsError && failure.kept && current) {
        savedHere();
        if (onKept) return;
      }
      quick?.fallback();`);
edit(sheet, `    try {
      current = await (heard && isDial(heard)`, `    const savedHere = () => {
      if (!current) return;
${answerBlock[1].replace("held: failure.message === HELD_MESSAGE,", "held: false,").replace(/^  /gm, "")}
    };
    const edit = startEdit(address, savedHere, () => rescueDraft(address, note));
    if (!edit) {
      busy.current = false;
      setSaving(false);
      onSaving?.(false);
      setQuickSaving(null);
      return;
    }
    try {
      current = await (heard && isDial(heard)`);
edit(sheet, `        },
      );
      setKept(null);
      finish(saved, current.lead, after);`, `        },
        edit.command,
      );
      setKept(null);
      finish(saved, current.lead, after);`);
edit(sheet, "    } finally {\n      busy.current = false;\n      setSaving(false);\n      onSaving?.(false);",
  "    } finally {\n      edit.finish();\n      busy.current = false;\n      setSaving(false);\n      onSaving?.(false);");

// A tapped field on the after-call page keeps the focus, so the keyboard opens.
// On its way there the focus is nowhere for a moment; look again before taking it.
// Remove this edit when the pinned web source has the same change.
edit("leads/wrap-up.tsx", `    if (document.activeElement === document.body)
      box.current?.focus({ preventScroll: true });
  });`, `    if (document.activeElement !== document.body) return;
    const later = window.setTimeout(() => {
      if (document.activeElement === document.body)
        box.current?.focus({ preventScroll: true });
    });
    return () => window.clearTimeout(later);
  });`);

// This version times no call. A call in the company's history may carry a length
// from elsewhere; the after-call page never repeats it as this phone's own.
edit(sheet, `      {heard &&
      heard.confirmation !== "dialer" &&
      heard.confirmation !== "lead_start" ? (
        <PhoneCallEvidence key={keepKey} call={heard} />
      ) : null}
`, "");
edit(sheet, `          line={
            after?.heard?.connected === true && !unanswered(after.heard)
              ? \`Talked \${talkTime(after.heard.durationSeconds ?? 0)} · just now\`
              : null
          }`, "          line={null}");

// Settings: the sign-in page's light and dark button as a row, and rows low
// enough to leave room between Sign out and the bar.
edit(work, "  LogOut,\n", "  LogOut,\n  Moon,\n  Sun,\n");
edit(work, 'import { late } from "../ui/late";', `import { late } from "../ui/late";
import { useTheme } from "../lightbox/theme-provider";`);
edit(work, '  const { signOut, signingOut, error } = useSalesXraySignOut("/login");', `  const { signOut, signingOut, error } = useSalesXraySignOut("/login");
  const theme = useTheme();
  const dark = theme?.resolved === "dark";
  const Mode = dark ? Sun : Moon;`);
edit(work, "<div className={css.item} key={href}>", "<div className={css.item} style={{ paddingBlock: 4 }} key={href}>");
edit(work, "        {links.map(([label, href]) => (", `        {theme && (
          <div className={css.item} style={{ paddingBlock: 4 }}>
            <button
              type="button"
              className={css.row}
              data-sx-feature="company_theme"
              onClick={() => theme.setPreference(dark ? "light" : "dark")}
            >
              <strong className={css.info}>{dark ? "Use light theme" : "Use dark theme"}</strong>
              <Mode aria-hidden size={21} />
            </button>
          </div>
        )}
        {links.map(([label, href]) => (`);

// Settings: "Delete account" stands on its button, with what it does beside it.
edit("account-delete.tsx", "            <span className={styles.rowLabel}>Delete account</span>",
  "            {reveal ? null : <span className={styles.rowLabel}>Delete account</span>}");

// Dark: the two plain buttons stand out from the black page.
edit(sheet, "<Button onClick={() => setNoting(true)}>Add a note</Button>",
  '<Button data-sx-plain="" onClick={() => setNoting(true)}>Add a note</Button>');
edit(work, "<Button disabled={signingOut} onClick={() => void signOut()}>",
  '<Button data-sx-plain="" disabled={signingOut} onClick={() => void signOut()}>');
edit("styles.css", "html[data-sx-wait-logout] body {", `html[data-theme="dark"] button[data-sx-plain] {
  border-color: var(--sx-muted);
  background: #2c2c2e;
}

html[data-sx-wait-logout] body {`);

// A call another app version put into the company's history stays on the lead.
// Say where it came from. A call logged by hand in this app is confirmed by its
// seller ("manual") and reads as before.
edit("leads/phone-call-text.ts", `"From the phone's call log"`, '"From another Sales XRay app version"', 2);
edit("leads/phone-call-text.ts", '            : "From the phone dialer",', `            : event.confirmation === "manual"
              ? "From the phone dialer"
              : "From another Sales XRay app version",`);
