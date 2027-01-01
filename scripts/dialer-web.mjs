// Apply only to the disposable web checkout used to build the dialer bundle.
// Fail on upstream changes instead of silently losing a capability boundary.
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const app = join(process.argv[2], "apps/sales-xray-web/app");
function edit(path, before, after) {
  const file = join(app, path);
  const source = readFileSync(file, "utf8");
  if (source.split(before).length !== 2) throw Error("Check dialer integration in " + path);
  writeFileSync(file, source.replace(before, () => after));
}

edit("company-door.tsx", "Save calls to leads automatically.", "Call a lead, then save how it went.");
edit("capture-setup/company-start.tsx", "Calls with leads are logged automatically. Turn this off to log calls\n          by hand.", "Save the outcome when you return to the app.");
edit("leads/phone-log-card.tsx", "Log work calls by themselves", "Calls with leads");
edit("leads/phone-setup-flow.tsx", "So your calls are logged and alerts arrive on time.", "So alerts arrive on time.");
const sheet = "leads/lead-sheet.tsx";
edit(sheet, "function heardLine(call: NativeCall): string {", `function heardLine(call: NativeCall): string {
  if (call.confirmation === "dialer" && call.endedMs !== null) {
    const elapsed = Math.max(0, Math.floor((call.endedMs - call.startedMs) / 1000));
    return "Time away from the app: " + Math.floor(elapsed / 60) + ":" + String(elapsed % 60).padStart(2, "0");
  }`);
edit(sheet, "function talkSeconds(call: NativeCall): number | null {", `function talkSeconds(call: NativeCall): number | null {
  if (call.confirmation === "dialer") return null;`);
edit(sheet, '        {wrapUp\n          ? talk === "talked"', '        {heard?.confirmation === "dialer" && talk !== "talked" ? "How did it go?" : wrapUp\n          ? talk === "talked"');
edit(sheet, '  "Call logged automatically from call history. Add notes (optional).";', '  "Add notes (optional).";');
edit(sheet, 'if (!found || silent || warning || askedFor.current === found.name) return;', 'if (!found || silent || warning || askedFor.current === found.name || inPhoneApp()) return;');

// The company shell handles setup through callLogHealth. Keep server-side
// recording preferences from offering a switch or a stale status in Settings.
edit("settings/privacy.tsx", "<AutoAnalysisPanel />", "");
edit("settings/settings-values.ts", "const recording = useRecording(signedIn);", "const recording = useRecording(false);");
edit("settings/settings-sections.ts", 'label: "Call uploads",', 'label: "Calling a lead",');
edit("settings/settings-sections.ts", 'hint: "Last upload, waiting and failed calls, recordings folder",', 'hint: "Call from a lead and save the result",');
const settings = "settings/sections.tsx";
edit(settings, "<MicrophoneAccess row />", "");
for (const panel of ["CallUploads", "CaptureSetupPanel"]) {
  edit(settings, "return <" + panel + " />;", 'return <p className={styles.hint}>Open a lead and tap Call. When you return, choose how it went.</p>;');
}
