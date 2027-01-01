// Synthetic API responses for the installed pages. Only for test and demo packages.
(() => {
  const fallback = window.fetch;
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
  const empty = { email: null, owner_reason: null, next_action_note: null,
    fields: [], source_fields: [], events: [], can_edit: true, can_assign: false, reps: [], call_mode: "phone" };
  const base = "/v1/lead-desk";
  const calls = leads.slice(1, 3).map((row, i) => ({
    id: "example-" + i, leadId: row.lead_id, name: row.name, company: null,
    stage: row.stage_label, seller: null, at: at(i ? -48 : -19), direction: "outgoing",
    seconds: i ? 0 : 253, outcome: i ? "unanswered" : "connected", ask: false, attach: false
  }));
  const details = new Map(leads.map(lead => {
    const events = calls.filter(call => call.leadId === lead.lead_id).map(call => ({
      kind: "call", event_id: call.id, at: call.at, actor_name: "Seller", actor_person_id: "member",
      direction: call.direction, via: "phone", duration_seconds: call.seconds,
      confirmation: "manual", connected: call.outcome === "connected",
      outcome: call.outcome === "connected" ? "connected" : "not_connected"
    }));
    return [base + "/leads/" + lead.lead_id, {...empty, lead, phone: lead.phone, events}];
  }));
  window.fetch = async (input, options) => {
    const path = new URL(input.url || input, location.href).pathname.replace(/\/$/, "");
    if (!path.startsWith("/v1/")) return fallback(input, options);
    if (window.fixtureOffline) throw new TypeError("Offline");
    if (path === "/v1/auth/password/login") {
      if (JSON.parse(options.body).email === "alternate") {
        sessionStorage.setItem("picture-session", "alternate");
        return json({authenticated: true});
      }
      if (!JSON.parse(options.body).new_password) return json({}, 409);
      sessionStorage.setItem("picture-session", "active");
      return json({ authenticated: true });
    }
    if (path === "/v1/auth/logout") {
      sessionStorage.removeItem("picture-session");
      return new Response(null, { status: 204 });
    }
    if (!sessionStorage.getItem("picture-session")) return json({}, 401);
    // Both demo sellers already have company logins and no pending invitation.
    if (path === "/v1/organisation/invites") return json({invites: []});
    if (sessionStorage.getItem("picture-session") === "alternate") {
      const other = {...leads[3], name:"Blue Sky", lead_id:"22222222-2222-4222-8222-222222222222",
        owner_person_id:"alternate", owner_name:"Alternate", phone:"0000000099", phone_last4:"0099"};
      if (path === "/v1/me/workspaces" || path === "/v1/me/sales-xray-workspaces") {
        const data = await (await fallback(input, options)).json();
        if (path === "/v1/me/workspaces") {
          data.person_id = "alternate";
          data.session_id = "test-alternate";
        }
        data.workspaces.find(w => w.tenant_id === "fixture").name = "Example Company";
        return json(data);
      }
      if (path === "/v1/me/company-access") return json({login:"alternate", issued:true});
      if (path === base + "/company-calls")
        return json({tenantId:"fixture", personId:"alternate", team:false, calls:[], due:0});
      if (path === base) {
        const desk = await (await fallback(input, options)).json();
        return json({...desk, me:{...desk.me,person_id:"alternate",name:"Alternate"}, queue:[other]});
      }
      if (path === base + "/leads") return json({leads:[other],total:1,next_offset:null});
      if (path === base + "/leads/" + other.lead_id) return json({...empty,lead:other,phone:other.phone,events:[]});
      if (path.startsWith(base + "/leads/")) return json({},404);
      return fallback(input,options);
    }
    if (path === "/v1/me/workspaces" || path === "/v1/me/sales-xray-workspaces") {
      const data = await (await fallback(input, options)).json();
      data.workspaces.find(w => w.tenant_id === "fixture").name = "Example Company";
      return json(data);
    }
    if (path === "/v1/me/company-access") return json({login:"seller", issued:true});
    if (path === base + "/company-calls")
      return json({ tenantId: "fixture", personId: "member", team: false, calls, due: 1 });
    if (path === base) {
      const desk = await (await fallback(input, options)).json();
      return json({ ...desk, queue: leads, numbers: { ...desk.numbers, calls: 2, connected: 1,
        talk_seconds: 253, new_assigned: 2 }, counts: { ...desk.counts, open: 6, new: 2,
        follow_up_due: 1, not_connected: 1, later_today: 2 } });
    }
    if (path === base + "/sides") return json({ inbound: { leads: 6, new: 2, to_call: 3, follow_ups: 3 },
      cold: { imported: 0, unworked: 0, attempted: 0 } });
    if (path === base + "/leads") return json({ leads, total: leads.length, next_offset: null });
    if (!path.startsWith(base + "/leads/")) return fallback(input, options);
    const resource = path.split("/").slice(0, 5).join("/");
    const detail = details.get(resource);
    if (!detail) return json({}, 404);
    const {lead} = detail;
    if (path === resource) return json(detail);
    const confirming = detail.events.find(event => event.kind === "call" &&
      path === resource + "/calls/" + event.event_id + "/confirmation");
    if (confirming && confirming.confirmation === "not_confirmed") {
      const body = JSON.parse(options.body);
      window.writes.push({ path, body });
      Object.assign(confirming, { confirmation: "manual", connected: body.connected,
        outcome: body.connected ? "connected" : "not_connected" });
      return json(detail);
    }
    if (path === resource + "/calls/phone" || path === resource + "/dispose") {
      const body = JSON.parse(options.body);
      window.writes.push({ path, body });
      lead.revision++;
      if (path.endsWith("/dispose")) {
        Object.assign(lead, { stage: body.stage || lead.stage, stage_label: body.stage ? "Follow-up" : lead.stage_label, next_action_at: body.follow_up_at,
          why: "Call back", why_kind: "later", last_result: body.connected ? "connected" : "unanswered",
          last_result_label: body.connected ? "Connected" : "Not connected",
          connected_calls: (lead.connected_calls || 0) + Number(body.connected) });
        detail.events.unshift({ kind: "result", at: at(0), actor_name: "Seller", stage: lead.stage,
          stage_label: lead.stage_label, connected: body.connected, next_action_at: body.follow_up_at });
      } else {
        lead.calls++;
        lead.attempts++;
        // The lead action sends a command only. A hand entry also has a start and is confirmed separately.
        const tracked = !!body.tracked_started_at;
        const savedAt = Date.now();
        detail.events.unshift({ kind: "call", event_id: crypto.randomUUID(),
          at: new Date(tracked ? Math.min(Date.parse(body.tracked_started_at), savedAt) : savedAt).toISOString(),
          actor_name: "Seller", actor_person_id: "member", simulated: false, duration_seconds: null,
          via: tracked ? "phone" : null, direction: tracked ? "outgoing" : null,
          app_call_id: tracked ? body.command_id : null, estimated: tracked ? null : true,
          confirmation: tracked ? "not_confirmed" : null, outcome: tracked ? "unknown" : null,
          connected: null, seconds_from: null, can_hide: tracked, private: false, mistake: false });
      }
      return json(detail);
    }
    return fallback(input, options);
  };
})();
