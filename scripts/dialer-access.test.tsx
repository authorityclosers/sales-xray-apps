// @vitest-environment happy-dom
import { act } from "react";
import { createRoot } from "react-dom/client";
import { expect, it, vi } from "vitest";
import { AccountAuth } from "./account-auth";
import { readSalesXrayWorkspaces } from "./sales-xray-workspaces";
import { companyEntry, companyRoute } from "./company-access";
import { telemetry } from "./telemetry";
import { CompanyArea } from "./company-areas";
import { ThemeProvider } from "./lightbox/theme-provider";
import { CompanyWork } from "./shell/company-work";
import { WorkspaceAccessContext } from "./workspace-access";

async function settings(check: (host: HTMLElement) => Promise<void>) {
  Object.assign(globalThis, { IS_REACT_ACT_ENVIRONMENT: true });
  vi.stubGlobal("fetch", async () => new Response(null, { status: 404 }));
  const host = document.body.appendChild(document.createElement("div"));
  const root = createRoot(host);
  try {
    await act(async () => root.render(
      <ThemeProvider controlEnabled>
        <WorkspaceAccessContext.Provider value={{
          status: "ready", authenticated: true, retry: vi.fn(),
          context: { tenantId: "org", personId: "seller", sessionId: "session", role: "member" },
          workspaces: [{ kind: "organisation", role: "member", tenant_id: "org", name: "Team", sales_xray_enabled: true }],
        }}>
          <CompanyArea.Provider value="settings"><CompanyWork /></CompanyArea.Provider>
        </WorkspaceAccessContext.Provider>
      </ThemeProvider>,
    ));
    await check(host);
  } finally {
    await act(async () => root.unmount());
    host.remove();
    vi.unstubAllGlobals();
  }
}

it("limits the signed-in shell to company pages", () => {
  for (const path of ["/dashboard", "/leads", "/analysis/calls/", "/organisation/invites", "/help/your-data", "/settings"])
    expect(companyRoute(path)).toBe(true);
  for (const path of ["/ask-dipak", "/chats", "/apps", "/coaching", "/reports", "/settings/profile",
    "/settings/team", "/settings/apps", "/settings/plan", "/plans", "/account/billing/return", "/analysis/new",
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
    await click("company_email");
    expect(element("#company-password")).toBeNull();
    expect(element('[data-sx-feature=signin_account_auth_terms]').getAttribute("href")).toBe("/terms");
    expect(element('[data-sx-feature=signin_account_auth_privacy_notice]').getAttribute("href")).toBe("/privacy");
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


it("keeps only company workspaces and phone screens when the website offers more", async () => {
  vi.spyOn(navigator, "userAgent", "get").mockReturnValue("Android SalesXrayApp/2 SalesXrayCompany/1");
  const personal = {tenant_id: "one", kind: "personal", name: "Private", role: null, sales_xray_enabled: true};
  const company = {tenant_id: "two", kind: "organisation", name: "Example", role: "owner", sales_xray_enabled: true};
  const signal = new AbortController().signal;
  vi.stubGlobal("fetch", async (path: string) => {
    if (path === "/v1/me/company-access")
      return Response.json({login: "member@example.test", issued: false, expanded_areas: true});
    if (path === "/v1/me/sales-xray-workspaces")
      return Response.json({selected_tenant_id: personal.tenant_id, workspaces: [personal, company]},
        {headers: {"x-sx-companies-only": "0"}});
    throw Error("Unexpected request");
  });
  try {
    const choices = await readSalesXrayWorkspaces(signal);
    expect(choices.workspaces).toEqual([company]);
    expect(choices.selected_tenant_id).toBeNull();
    expect(choices.companiesOnly).toBe(true);
    expect((await companyEntry(signal, false)).expanded).toBe(false);
    for (const path of ["/chats", "/settings/team", "/apps", "/review", "/coaching", "/analysis/new"])
      expect(companyRoute(path, true)).toBe(false);
  } finally {
    vi.restoreAllMocks();
    vi.unstubAllGlobals();
  }
});

it("resets the alert address once on confirmed sign-out before leaving the page", async () => {
  const { requestSalesXrayLogout } = await import("./account-navigation");
  const methods: string[] = [];
  const phone = Object.assign(new EventTarget(), {
    postMessage(raw: string) {
      const { id, method } = JSON.parse(raw);
      methods.push(method);
      phone.dispatchEvent(new MessageEvent("message", {
        data: JSON.stringify({ id, ok: true, result: {} }),
      }));
    },
  });
  vi.stubGlobal("SXPhone", phone);
  let status = 409;
  vi.stubGlobal("fetch", async () => new Response(null, { status }));
  try {
    await expect(requestSalesXrayLogout()).rejects.toThrow("logout_unconfirmed");
    expect(methods).toEqual([]);
    status = 204;
    await requestSalesXrayLogout();
    expect(methods).toEqual(["pushReset"]);
  } finally {
    vi.unstubAllGlobals();
  }
});

it("switches between light and dark in Settings", () => settings(async host => {
  const row = () => host.querySelector<HTMLButtonElement>('[data-sx-feature="company_theme"]')!;
  expect(row().textContent).toBe("Use dark theme");
  await act(async () => row().click());
  expect(document.documentElement.dataset.theme).toBe("dark");
  expect(row().textContent).toBe("Use light theme");
  await act(async () => row().click());
  expect(document.documentElement.dataset.theme).toBe("light");
}));

it("names account deletion once in Settings", () => settings(async host => {
  expect(host.textContent?.match(/Delete account/g)).toHaveLength(1);
  expect(host.querySelector('[data-sx-feature="account_delete_delete_account"]')?.textContent).toBe("Delete account");
  expect(host.textContent).toContain("Close your account and delete its data.");
}));

it("marks Sign out for the clearer dark button", () => settings(async host => {
  expect(host.querySelector("button[data-sx-plain]")?.textContent).toContain("Sign out");
}));
