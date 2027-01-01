// @vitest-environment happy-dom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { expect, it, vi } from "vitest";
import { AccountAuth } from "./account-auth";
import { companyRoute } from "./company-access";
import { telemetry } from "./telemetry";

it("limits the signed-in shell to company pages", () => {
  for (const path of ["/dashboard", "/leads", "/analysis/calls/", "/organisation/invites", "/help/your-data", "/settings"])
    expect(companyRoute(path)).toBe(true);
  for (const path of ["/ask-dipak", "/chats", "/apps", "/coaching", "/reports", "/settings/profile",
    "/settings/apps", "/settings/plan", "/plans", "/account/billing/return", "/analysis/new",
    "/leads/money", "/analysis/calls?view=reports", "/analysis/calls/id", "/review", "/leads?tab=sources"])
    expect(companyRoute(path)).toBe(false);
});

it("offers configured member methods and checks the email code and session before opening", async () => {
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  vi.spyOn(navigator, "userAgent", "get").mockReturnValue("Android SalesXrayApp/2 SalesXrayCompany/1");
  const id = "11111111-1111-4111-8111-111111111111";
  const host = document.body.appendChild(document.createElement("div"));
  const root = createRoot(host);
  const timing = {expires_in_seconds: 600, resend_after_seconds: 60};
  const requests: string[] = [];
  vi.stubGlobal("fetch", async (url: string) => {
    const path = url.split("?")[0];
    requests.push(path);
    if (path.endsWith("/config")) return Response.json({...timing, enabled: true, consent_version: "v1",
      google_enabled: true, apple_enabled: true, facebook_enabled: true });
    if (path.endsWith("/request")) return Response.json({...timing, accepted: true});
    if (path.endsWith("/verify")) return Response.json({authenticated: true, person_id: id,
      account_created: false, profile_complete: true});
    if (path === "/v1/me/workspaces") return Response.json({person_id: id, session_id: id,
      selected_tenant_id: id, workspaces: [{tenant_id: id, name: "Example"}]});
    throw Error("Unexpected request");
  });
  const done = vi.fn();
  const element = (selector: string) => host.querySelector<HTMLInputElement>(selector)!;
  const click = (feature: string) => act(async () => element('[data-sx-feature="' + feature + '"]').click());
  const input = (selector: string, value: string) => act(async () => {
    const field = element(selector);
    Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value")!.set!.call(field, value);
    field.dispatchEvent(new Event("input", {bubbles: true}));
  });
  try {
    await act(async () => root.render(<AccountAuth onAuthenticated={done} />));
    expect(element("#company-login")).toBeTruthy();
    expect(host.textContent).toContain("Continue with Google");
    expect(host.textContent).toContain("Sign in with Apple");
    expect(host.textContent).not.toMatch(/Facebook|create account|sign up/i);
    await click("signin_email_open");
    await input("#account-email", "member@example.test");
    await click("signin_email_send_code");
    expect(requests.some(p => p.endsWith("/request"))).toBe(false);
    await click("signin_account_auth_consent");
    expect(done).not.toHaveBeenCalled();
    await input("#account-code", "123456");
    if (!requests.some(p => p.endsWith("/verify"))) await click("signin_code_verify");
    expect(requests.slice(-2)).toEqual(["/v1/auth/email-code/verify", "/v1/me/workspaces"]);
    expect(done).toHaveBeenCalledOnce();
    expect(requests.join(" ")).not.toContain("/telemetry/");
    expect(Reflect.get(telemetry, "enabled")).toBe(false);
  } finally {
    await act(async () => root.unmount());
    host.remove();
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  }
});
