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
edit(sheet, "function heardLine(call: NativeCall): string {", `function heardLine(call: NativeCall): string {
  if (call.confirmation === "dialer" && call.endedMs !== null) {
    const elapsed = Math.max(0, Math.floor((call.endedMs - call.startedMs) / 1000));
    return "Time away from the app: " + Math.floor(elapsed / 60) + ":" + String(elapsed % 60).padStart(2, "0");
  }`);
edit(sheet, "function talkSeconds(call: NativeCall): number | null {", `function isDial(call: NativeCall | null | undefined): boolean {
  return call?.confirmation === "dialer" || call?.confirmation === "lead_start";
}
function talkSeconds(call: NativeCall): number | null {
  if (isDial(call)) return null;`);
edit(sheet, '        {wrapUp\n          ? talk === "talked"', '        {isDial(heard) && talk !== "talked" ? "How did it go?" : wrapUp\n          ? talk === "talked"');
edit(sheet, '  "Call logged automatically from call history. Add notes (optional).";', '  "Add notes (optional).";');
edit(sheet, 'if (!found || silent || warning || askedFor.current === found.name) return;', 'if (!found || silent || warning || askedFor.current === found.name || inPhoneApp()) return;');

// ACTION_DIAL can be cancelled. No call write until the seller actually answers.
// Reuse the same command id on retries and never put time away in duration_seconds.
edit(sheet, "if (company.ready) {", "if (!inPhoneApp() && company.ready) {", 2);
edit(sheet, 'company.ready ? " from the company number"', '!inPhoneApp() && company.ready ? " from the company number"');
edit(sheet, "if (logged.current !== key) {", "if (!isDial(call) && logged.current !== key) {", 2);
edit(sheet, "current = await beforeSave().catch", `current = await (heard && isDial(heard)
        ? logPhoneCall(heard.leadId, null, heard.appCallId, heard.startedMs)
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
