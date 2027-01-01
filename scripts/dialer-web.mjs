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
edit("leads/native-phone.ts", "export async function pushStatus()", `export function pushReset() {
  return ask("pushReset", {}, 3000).catch(() => undefined);
}

export async function pushStatus()`);
edit("account-navigation.tsx", 'import { forgetTyped } from "./leads/typed-text";', `import { forgetTyped } from "./leads/typed-text";
import { pushReset } from "./leads/native-phone";`);
edit("account-navigation.tsx", "  await forgetPerson();", "  await Promise.all([forgetPerson(), pushReset()]);");

// The page can open before either store was prepared. Apply the same rules to
// both queue readers, including a mirror that becomes readable after startup.
const queue = "sync/write-queue.ts";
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
edit(queue, "  const label = writeLabel(method, url);", `  const safeBody = companyBody(url, init.body);
  if (safeBody === false) throw new Error("Unsupported request");
  init = { ...init, body: safeBody };
  const label = writeLabel(method, url);`);
edit(queue, "parsed.filter(isWrite)", "companyWrites(parsed)");
edit(queue, "value.filter(isWrite)", "companyWrites(value)");
edit(queue, "        if (!item || item.state !== \"waiting\") continue;",
  '        if (!item || item.identity !== who || item.state !== "waiting") continue;');
edit(queue, "          remove(item.id);\n          savedAt", "          rememberClosed(item.id);\n          remove(item.id);\n          savedAt");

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
edit("last-access.ts", "export function forgetAccess(): void {", "export function forgetAccess(): void {\n  claimTyped(null);");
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
