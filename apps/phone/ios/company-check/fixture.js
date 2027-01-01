// Synthetic responses for a loopback simulator session. No customer service is contacted.
(() => {
  const fallback = window.fetch.bind(window);
  window.writes = [];
  const tenant = { tenant_id: "fixture", name: "Example Company" };
  const json = (value, status = 200) => new Response(JSON.stringify(value), {
    status, headers: { "content-type": "application/json" }
  });
  const at = minutes => new Date(Date.now() + minutes * 60000).toISOString();
  const leads = [
    ["Amber Kite", "new", "New", "Call now", "new", null, "Product demo"],
    ["Indigo Comet", "interested", "Interested", "Send details", "due", -10, "Team access"],
    ["Coral Orbit", "follow_up", "Follow-up", "Try again", "retry", 35, "Walkthrough"],
    ["Mint Cloud", "new", "New", "First call", "new", null, "Sample kit"],
    ["Ochre Moon", "follow_up", "Follow-up", "Confirm meeting", "later", 125, "Group demo"],
    ["Silver Meadow", "interested", "Interested", "Check availability", "later", 1440, "Event booking"]
  ].map(([name, stage, stage_label, why, why_kind, offset, interest], i) => {
    const phone = String(i + 1).padStart(10, "0");
    const calls = i === 1 || i === 2 ? 1 : 0;
    return {
      lead_id: "11111111-1111-4111-8111-11111111111" + (i + 1), name, revision: 1,
      phone, phone_last4: phone.slice(-4), company: null, city: null, language: null, interest,
      stage, stage_label, why, why_kind, next_action_at: offset == null ? null : at(offset),
      owner_person_id: "member", owner_name: "Seller", source: "manual", source_label: "Added by hand",
      created_at: at(i ? -180 * i : -4), attempts: calls, calls, last_result: null, last_result_label: null,
      test_data: true
    };
  });
  const lead = leads[0];
  const saved = JSON.parse(sessionStorage.getItem("fixture-outcome") || "null");
  if (saved) Object.assign(lead, saved);
  const detail = { lead, phone: lead.phone, email: null, owner_reason: null, next_action_note: null,
    fields: [], source_fields: [], events: [], can_edit: true, can_assign: false, reps: [], call_mode: "phone" };
  const base = "/v1/lead-desk";
  const first = base + "/leads/" + lead.lead_id;
  const calls = leads.slice(1, 3).map((row, i) => ({
    id: "example-" + i, leadId: row.lead_id, name: row.name, company: null,
    stage: row.stage_label, seller: null, at: at(i ? -48 : -19), direction: "outgoing",
    seconds: i ? 0 : 253, outcome: i ? "unanswered" : "connected", ask: false, attach: false
  }));
  window.fetch = async (input, options) => {
    const path = new URL(input.url || input, location.href).pathname.replace(/\/$/, "");
    if (!path.startsWith("/v1/")) return fallback(input, options);
    if (path === "/v1/auth/email-code/config")
      return json({ enabled: true, google_enabled: true, apple_enabled: true, consent_version: "fixture",
        expires_in_seconds: 600, resend_after_seconds: 60 });
    if (path === "/v1/auth/logout") {
      sessionStorage.removeItem("picture-session");
      sessionStorage.removeItem("fixture-outcome");
      await fallback("/__logout");
      return new Response(null, {status:204});
    }
    if (path === "/v1/auth/password/login") {
      if (window.second) {
        sessionStorage.setItem("picture-session", "second");
        return json({ authenticated: true });
      }
      if (!JSON.parse(options.body).new_password) return json({}, 409);
      sessionStorage.setItem("picture-session", "active");
      return json({ authenticated: true });
    }
    if (path.startsWith("/v1/telemetry")) {
      await fallback("/__fail/telemetry");
      return json({}, 403);
    }
    if (!sessionStorage.getItem("picture-session")) return json({}, 401);
    const second = sessionStorage.getItem("picture-session") === "second";
    const member = second ? "another-member" : "member";
    if (second) tenant.name = "Second Example";
    if (path === "/v1/me/workspaces") return json({ person_id: member, session_id: "sample-" + member,
      selected_tenant_id: tenant.tenant_id, workspaces: [tenant] });
    if (path === "/v1/me/sales-xray-workspaces") return json({ selected_tenant_id: tenant.tenant_id,
      workspaces: [{ ...tenant, kind: "organisation", role: "member", sales_xray_enabled: true }] });
    if (path === "/v1/me/company-access") return json({ login: "seller", issued: true, expanded_areas: false });
    if (path === base + "/company-calls")
      return json({ tenantId: "fixture", personId: member, team: false, calls: second ? [] : calls, due: second ? 0 : 1 });
    if (path === base) {
      const desk = { me: { person_id: "member", name: "Seller", role: "member", can_manage: false },
        numbers: { follow_ups_done: 0 }, counts: { unassigned: null },
        call_mode: "phone", sandbox: false, generated_at: at(0) };
      return json({ ...desk, queue: leads, numbers: { ...desk.numbers, calls: 2, connected: 1,
        talk_seconds: 253, new_assigned: 2 }, counts: { ...desk.counts, open: 6, new: 2,
        follow_up_due: 1, not_connected: 1, later_today: 2 } });
    }
    if (path === base + "/sides") return json({ inbound: { leads: 6, new: 2, to_call: 3, follow_ups: 3 },
      cold: { imported: 0, unworked: 0, attempted: 0 } });
    if (path === base + "/leads") {
      const rows = second ? [] : location.search.includes("follow_ups")
        ? leads.filter(row => row.next_action_at) : leads;
      return json({ leads: rows, total: rows.length, next_offset: null });
    }
    if (path === first) return json(detail);
    if (path === first + "/calls/phone" || path === first + "/dispose") {
      const body = JSON.parse(options.body);
      window.writes.push({ path, body });
      lead.revision++;
      if (path.endsWith("/dispose")) {
        Object.assign(lead, { stage: body.stage, stage_label: "Follow-up", next_action_at: body.follow_up_at,
          why: "Call back", why_kind: "later", last_result: "connected", last_result_label: "Connected" });
        sessionStorage.setItem("fixture-outcome", JSON.stringify(lead));
        detail.events.unshift({ kind: "result", at: at(0), actor_name: "Seller", stage: lead.stage,
          stage_label: lead.stage_label, connected: body.connected, next_action_at: body.follow_up_at });
      } else {
        lead.calls++;
        lead.attempts++;
        detail.events.unshift({ kind: "call", app_call_id: body.command_id, at: body.tracked_started_at,
          actor_name: "Seller", via: "phone", duration_seconds: null });
      }
      return json(detail);
    }
    return json({}, 404);
  };
})();
