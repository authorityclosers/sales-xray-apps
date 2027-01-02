// Copied next to the lead screen in the disposable web export checkout.
import { act } from "react";
import { createRoot } from "react-dom/client";
import { expect, it, vi } from "vitest";
import { CallOutcome, LeadSheet, useTyping } from "./lead-sheet";
import { WrapUpFrame } from "./wrap-up";
import type { LeadDetail } from "./leads-client";
import { parseCall } from "./native-phone";
import { CompanyArea } from "../company-areas";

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

it("gives a tapped field the focus and keeps it on the page when a tapped answer goes", async () => {
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
  vi.stubGlobal("matchMedia", (query: string) => ({
    matches: query === "(pointer: coarse)", addEventListener() {}, removeEventListener() {},
  }));
  function Lead({ answered }: { answered: boolean }) {
    useTyping();
    return <WrapUpFrame name="Lead">{answered ? <textarea /> : <button>Answer</button>}</WrapUpFrame>;
  }
  const settle = () => act(async () => new Promise(done => setTimeout(done, 20)));
  const host = document.body.appendChild(document.createElement("div"));
  const root = createRoot(host);
  try {
    await act(async () => root.render(<Lead answered={false} />));
    expect(document.activeElement?.textContent).toBe("Answer");
    await act(async () => root.render(<Lead answered />));
    await settle();
    const page = document.querySelector<HTMLElement>('[data-wrap-up] [role="dialog"]')!;
    expect(document.activeElement).toBe(page);
    // The order of a real tap: the old focus goes, the page hears of it with the
    // focus nowhere, and the field gets it only if nothing else took it meanwhile.
    const field = page.querySelector("textarea")!;
    act(() => {
      page.blur();
      page.dispatchEvent(new FocusEvent("focusout", { bubbles: true, relatedTarget: field }));
    });
    expect(document.activeElement).toBe(document.body);
    field.focus();
    await settle();
    expect(document.activeElement).toBe(field);
  } finally {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
  }
});

it("never says how long a call from the company's history was as if this phone had timed it", async () => {
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
  Element.prototype.scrollIntoView = () => undefined;
  const id = "11111111-1111-4111-8111-111111111111";
  const call = (direction: string, seconds: number) => ({
    kind: "call", event_id: "call", at: new Date(Date.now() - 60_000).toISOString(), via: "phone", direction,
    duration_seconds: seconds, confirmation: "call_log", connected: true, outcome: "connected", actor_name: "Seller",
  });
  for (const event of [call("outgoing", 253), call("incoming", 41), { ...call("outgoing", 253), confirmation: null }]) {
    vi.stubGlobal("fetch", async (url: string) => String(url).split("?")[0].endsWith("/leads/" + id)
      ? Response.json({
        lead: { lead_id: id, name: "Lead", revision: 1, stage: "new", stage_label: "New", attempts: 1, calls: 1,
          source: "manual", source_label: "Added by hand", created_at: new Date().toISOString(), next_action_at: null },
        fields: [], source_fields: [], events: [event], reps: [], can_edit: true, call_mode: "phone",
      }) : Response.json({}, { status: 404 }));
    const host = document.body.appendChild(document.createElement("div"));
    const root = createRoot(host);
    try {
      await act(async () => root.render(
        <LeadSheet leadId={id} me={null} onClose={() => undefined} onChanged={() => undefined} />
      ));
      await act(async () => new Promise(done => setTimeout(done, 20)));
      // The question is still asked, with its answer chosen.
      const page = document.querySelector("[data-wrap-up]");
      expect(page?.textContent).toContain("What happens next?");
      expect(page?.textContent).not.toMatch(/phone says|talked for|talked \d|4\s?min|41\s?s|just now/i);
    } finally {
      await act(async () => root.unmount());
      host.remove();
      vi.unstubAllGlobals();
    }
  }
});

it("says which calls another app version added to a lead, and keeps this app's own as they were", async () => {
  vi.stubGlobal("IS_REACT_ACT_ENVIRONMENT", true);
  Element.prototype.scrollIntoView = () => undefined;
  const id = "11111111-1111-4111-8111-111111111111";
  const at = (days: number) => new Date(Date.now() - days * 86_400_000).toISOString();
  const call = (n: number, more: object) => ({
    kind: "call", event_id: "call" + n, at: at(n), actor_name: "Seller", via: "phone", direction: "outgoing",
    duration_seconds: 0, connected: true, outcome: "connected", ...more,
  });
  vi.stubGlobal("fetch", async (url: string) => String(url).split("?")[0].endsWith("/leads/" + id)
    ? Response.json({
      lead: { lead_id: id, name: "Lead", revision: 1, stage: "follow_up", stage_label: "Follow-up", attempts: 5, calls: 5,
        source: "manual", source_label: "Added by hand", created_at: at(9), next_action_at: null },
      fields: [], source_fields: [], reps: [], can_edit: true, call_mode: "phone", events: [
        // Another version: taken, cut and made.
        call(1, { direction: "incoming", duration_seconds: 253, confirmation: "call_log" }),
        call(2, { direction: "rejected", connected: false, outcome: "not_connected", confirmation: "call_log" }),
        call(3, { duration_seconds: 65, confirmation: "call_log" }),
        // This app: logged by hand and answered, and from the Call button.
        call(4, { confirmation: "manual" }),
        call(5, { via: null, direction: null, duration_seconds: null, estimated: true, connected: null, outcome: null }),
      ],
    }) : Response.json({}, { status: 404 }));
  const host = document.body.appendChild(document.createElement("div"));
  const root = createRoot(host);
  try {
    await act(async () => root.render(
      <CompanyArea.Provider value="leads">
        <LeadSheet leadId={id} me={null} onClose={() => undefined} onChanged={() => undefined} />
      </CompanyArea.Provider>
    ));
    await act(async () => new Promise(done => setTimeout(done, 20)));
    const rows = [...document.querySelectorAll('li[data-kind="call"]')].map(row => row.textContent);
    expect(rows).toHaveLength(5);
    const other = "From another Sales XRay app version";
    expect(rows[0]).toMatch(/^They called Seller · 4\s?min 13\s?s/);
    expect(rows[0]).toContain(other);
    expect(rows[1]).toContain("Seller cut their call" + other);
    expect(rows[2]).toMatch(/^Seller called · 1\s?min 5\s?s/);
    expect(rows[2]).toContain(other);
    expect(rows[3]).toContain("Seller called · ConnectedFrom the phone dialer");
    expect(rows[4]).toContain("Seller dialled");
    expect(rows[4]).not.toContain("From ");
    expect(document.body.textContent).not.toMatch(/call log|call history/i);
  } finally {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
  }
});
