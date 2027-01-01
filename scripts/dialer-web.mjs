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

const sheet = "leads/lead-sheet.tsx";
edit(sheet, "function heardLine(call: NativeCall): string {", `function heardLine(call: NativeCall): string {
  if (call.confirmation === "dialer" && call.endedMs !== null) {
    const elapsed = Math.max(0, Math.floor((call.endedMs - call.startedMs) / 1000));
    return "Time away from the app: " + Math.floor(elapsed / 60) + ":" + String(elapsed % 60).padStart(2, "0");
  }`);
edit(sheet, "function talkSeconds(call: NativeCall): number | null {", `function talkSeconds(call: NativeCall): number | null {
  if (call.confirmation === "dialer") return null;`);
edit(sheet, '        {wrapUp\n          ? talk === "talked"', '        {heard?.confirmation === "dialer" && talk !== "talked" ? "How did it go?" : wrapUp\n          ? talk === "talked"');
edit(sheet, '{wrapUp && heard?.confirmation === "call_log" ? (', '{false ? (');
edit(sheet, 'if (!found || silent || warning || askedFor.current === found.name) return;', 'if (!found || silent || warning || askedFor.current === found.name || inPhoneApp()) return;');

// An old workspace preference must not offer setup, even during an offline start.
for (const [file, name] of [
  ["capture-setup/capture-setup-gate.tsx", "CaptureSetupGate"],
  ["leads/phone-onboarding.tsx", "PhoneOnboarding"],
  ["shell/uploads-blocked.tsx", "UploadsBlockedBanner"],
  ["settings/auto-analysis-panel.tsx", "AutoAnalysisPanel"],
]) {
  edit(file, "export function " + name + "() {", "export function " + name + "() { return null; }\nfunction " + name + "WithHistory() {");
}
const settings = "settings/sections.tsx";
edit(settings, "<MicrophoneAccess row />", "");
for (const panel of ["CallUploads", "CaptureSetupPanel"]) {
  edit(settings, "return <" + panel + " />;", 'return <p className={styles.hint}>Open a lead and tap Call. When you return, choose how it went.</p>;');
}
