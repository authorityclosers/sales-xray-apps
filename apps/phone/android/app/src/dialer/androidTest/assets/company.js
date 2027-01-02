// Test APK only. The installed release supplies the pages, bridge and dialer.
(() => {
  const person = sessionStorage.testSeller || "MEMBER";
  const id = "11111111-1111-4111-8111-111111111111";
  const tenant = { tenant_id: "fixture", name: "Example" };
  const privateSpace = {tenant_id: "personal", name: "Private", kind: "personal", role: null, sales_xray_enabled: true};
  const now = new Date().toISOString();
  const lead = { lead_id: id, name: "Sample", revision: 1, company: null, city: null,
    language: null, interest: null, phone_last4: "0".repeat(4), stage: "new", stage_label: "New",
    source: "manual", source_label: "Added by hand", owner_person_id: person, owner_name: "Seller",
    why: "Call back now", why_kind: "due", next_action_at: null, created_at: now, attempts: 0,
    calls: 0, last_result: null, last_result_label: null, test_data: true };
  const detail = { lead, phone: "0".repeat(8), email: null, owner_reason: null, next_action_note: null,
    fields: [], source_fields: [], events: [], can_edit: true, can_assign: false, reps: [], call_mode: "phone" };
  const real = window.fetch;
  Object.defineProperty(navigator, "onLine", { get: () => !sessionStorage.testOffline });
  const json = (value, status = 200) => new Response(JSON.stringify(value), {
    status, headers: { "content-type": "application/json" }
  });
  window.writes = [];
  window.checks = [];
  window.fetch = async (input, options) => {
    const path = new URL(input.url || input, location.href).pathname.replace(/\/$/, "");
    if (!path.startsWith("/v1/")) return real(input, options);
    window.checks.push(path);
    if (sessionStorage.testSeller) {
      if (path === "/v1/auth/password/login") {
        sessionStorage.testSeller = JSON.parse(options.body).email;
        return json({ authenticated: true });
      }
      if (path === "/v1/auth/logout") {
        sessionStorage.testSeller = "out";
        return new Response(null, {status:204});
      }
      if (sessionStorage.testSeller === "out")
        return new Response("{}", {status: 401, headers: {"x-sx-session-ended": "1"}});
      if (path === "/v1/organisation/invites") return json({invites: []});
      if (path.endsWith("/notes")) return json({}, 409);
      if (path === "/v1/me/workspaces") return json({ person_id: sessionStorage.testSeller,
        session_id: "test-" + sessionStorage.testSeller, selected_tenant_id: tenant.tenant_id, workspaces: [tenant] });
      if (path === "/v1/lead-desk/company-calls") return json({tenantId:"fixture",
        personId:sessionStorage.testSeller,team:false,calls:[],due:0});
    }
    if (path === "/v1/me/account-deletion") {
      if (options?.method !== "POST") return json({ confirm_word: "DELETE", fresh_sign_in: true });
      if (JSON.parse(options.body).confirm !== "DELETE") return json({}, 400);
      window.deleteAttempts = (window.deleteAttempts || 0) + 1;
      return window.acceptDeletion ? json({ closed: true }) : json({}, 409);
    }
    if (path === "/v1/organisation/invites") return json({invites: [{
      invite_id: id, tenant_id: id, role: "member", organisation_name: "Example"
    }]});
    if (path === "/v1/me/workspaces") return json({ person_id: person, session_id: "test-" + person,
      selected_tenant_id: tenant.tenant_id, workspaces: [tenant, {tenant_id: privateSpace.tenant_id, name: privateSpace.name}] });
    if (path === "/v1/me/sales-xray-workspaces") return json({ selected_tenant_id: tenant.tenant_id,
      workspaces: [privateSpace, { ...tenant, kind: "organisation", role: "member", sales_xray_enabled: true }] });
    if (path === "/v1/me/company-access") return json({ login: "member@example.test", issued: false, expanded_areas: true });
    if (path === "/v1/lead-desk") return json({ me: { person_id: person, name: "Seller", role: "member", can_manage: false },
      numbers: { calls: 0, connected: 0, talk_seconds: 0, follow_ups_done: 0, new_assigned: 1 },
      counts: { open: 1, new: 1, follow_up_due: 0, not_connected: 0, later_today: 0, unassigned: null },
      queue: [lead], call_mode: "phone", sandbox: false, generated_at: now });
    if (path === "/v1/lead-desk/sides") return json({ inbound: { leads: 1, new: 1, to_call: 1, follow_ups: 0 },
      cold: { imported: 0, unworked: 0, attempted: 0 } });
    if (path === "/v1/lead-desk/leads") return json({ leads: [lead], total: 1, next_offset: null });
    const base = "/v1/lead-desk/leads/" + id;
    if (path === base) return json(detail);
    if (path === base + "/notes" || path === base + "/follow-up") {
      const body = JSON.parse(options.body);
      if (path.endsWith("/notes")) sessionStorage.savedNote = body.note;
      if (body.expected_revision) {
        sessionStorage.revisions = (sessionStorage.revisions || "") + path.split("/").pop() + ":" + body.expected_revision + ",";
        lead.revision = body.expected_revision + 1;
      }
      return json(detail);
    }
    if (path === base + "/calls/phone" || path === base + "/dispose") {
      const body = JSON.parse(options.body);
      window.writes.push({ path, body });
      if (path.endsWith("/dispose")) {
        lead.next_action_at = body.follow_up_at;
        detail.events.unshift({ kind: "result", connected: body.connected, at: new Date().toISOString() });
        window.savedFollowUp = lead.next_action_at;
      } else {
        // Like the server, count each command once, even across page loads.
        const calls = JSON.parse(sessionStorage.callRequests || "[]");
        calls.push(body);
        sessionStorage.callRequests = JSON.stringify(calls);
        lead.calls = lead.attempts = new Set(calls.map(call => call.command_id)).size;
        sessionStorage.callCount = String(lead.calls);
        if (calls.slice(0, -1).some(call => call.command_id === body.command_id)) return json(detail);
        detail.events.unshift({ kind: "call", app_call_id: body.command_id, at: new Date().toISOString(), via: "phone" });
      }
      lead.revision++;
      return json(detail);
    }
    return json({}, 404);
  };
})();
