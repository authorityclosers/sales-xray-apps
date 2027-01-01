// Copied next to the lead screen in the disposable web export checkout.
import { act } from "react";
import { createRoot } from "react-dom/client";
import { expect, it, vi } from "vitest";
import { CallOutcome } from "./lead-sheet";
import type { LeadDetail } from "./leads-client";
import { parseCall } from "./native-phone";

vi.mock("next/link", () => ({ default: ({children}: {children: unknown}) => children }));
it("shows one question on replay, without displaying a duration or claiming a connection", async () => {
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
  vi.stubGlobal("fetch", () => new Promise(() => undefined));
  Element.prototype.scrollIntoView = () => undefined;
  const host = document.body.appendChild(document.createElement("div"));
  const root = createRoot(host);
  try {
    const detail = {
      lead: { lead_id: "fixture", name: "Lead", revision: 1, stage: "new", attempts: 1, calls: 1 },
      fields: [], source_fields: [], events: [], reps: [], can_edit: true, call_mode: "phone",
    } as unknown as LeadDetail;
    const startedMs = Date.now();
    const heard = parseCall({
      appCallId: "one", leadId: "fixture", startedMs, endedMs: startedMs,
      connected: null, confirmation: "lead_start", durationSeconds: null, result: "unknown", final: true,
    });
    expect(heard).toBeTruthy();
    for (let i = 0; i < 2; i++) {
      await act(async () => root.render(
        <CallOutcome detail={detail} submitLabel="Save" attention wrapUp heard={heard}
          beforeSave={async () => detail} onSaved={() => undefined} />
      ));
    }
    expect(host.querySelectorAll("[data-after-call]")).toHaveLength(1);
    expect(host.textContent).toContain("How did it go?");
    expect(host.textContent).not.toMatch(/time away|(?:^|[^0-9])0:00(?![0-9])/i);
    await act(async () => host.querySelector<HTMLButtonElement>("[data-sx-feature=wrap_up_talked]")!.click());
    // The follow-up picker can say “Tomorrow 10:00 am”. Reject a standalone
    // zero duration as well as elapsed-time copy on either question step.
    expect(host.textContent).not.toMatch(/time away|(?:^|[^0-9])0:00(?![0-9])/i);
    expect(host.textContent).not.toMatch(/talked for|automatically|call history|recordings folder/i);
  } finally {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
  }
});

it("an immediate redial is a different question even on the same lead", async () => {
  const { answeredCallFor, callAnswered } = await import("./pending-answer");
  const account = "fixture:member";
  const at = Date.now();
  answeredCallFor(account, "same", at);
  expect(callAnswered(account, { leadId: "same", startedMs: at - 2000, endedMs: at })).toBe(true);
  expect(callAnswered(account, { leadId: "same", startedMs: at + 100, endedMs: at + 1500 })).toBe(false);
});

it("rechecks an open lead after account confirmation without publishing the account", async () => {
  const { setCallAccount } = await import("./native-phone");
  const ready = vi.fn();
  window.addEventListener("sx:dial-account-ready", ready);
  try {
    setCallAccount("fixture:member");
    setCallAccount("fixture:member");
    setCallAccount(null);
    expect(ready).toHaveBeenCalledTimes(1);
    expect(ready.mock.calls[0][0].detail).toBeUndefined();
    setCallAccount("fixture:other");
    expect(ready).toHaveBeenCalledTimes(2);
  } finally {
    setCallAccount(null);
    window.removeEventListener("sx:dial-account-ready", ready);
  }
});
