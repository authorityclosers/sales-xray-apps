"use client";

// Installed only in the phone export. The server supplies membership, roles and lead access.
import { useEffect, useState } from "react";
import { CalendarClock, ChevronRight, ContactRound, Phone, Settings } from "lucide-react";
import { usePathname } from "next/navigation";
import { DeleteAccountRow } from "./account-delete";
import { useSalesXraySignOut } from "./account-navigation";
import { CompanyCalls } from "./calls/company-calls";
import { LeadSheet } from "./leads/lead-sheet";
import { readDesk, readLeads, type Desk, type LeadPage } from "./leads/leads-client";
import { useTheme } from "./lightbox/theme-provider";
import { AfterCallGuard } from "./shell/after-call-guard";
import { Button } from "./ui/kit";
import { UUID_RE } from "./uuid";
import { useWorkspaceAccess } from "./workspace-access";
import css from "./calls/company-calls.module.css";
import shell from "./shell/lightbox-shell.module.css";

const tabs = [
  ["/dashboard", "Calls", Phone],
  ["/leads", "Leads", ContactRound],
  ["/leads?view=follow_ups", "Follow-ups", CalendarClock],
  ["/settings", "Settings", Settings],
] as const;

function Leads({ follow }: { follow: boolean }) {
  const [desk, setDesk] = useState<Desk>();
  const [list, setList] = useState<LeadPage>();
  const [failed, setFailed] = useState(false);
  const [reload, refresh] = useState(0);
  const [offset, setOffset] = useState(0);
  const [search, setSearch] = useState("");
  const id = new URLSearchParams(window.location.search).get("lead");
  useEffect(() => {
    const controller = new AbortController();
    const signal = controller.signal;
    setFailed(false);
    const timer = setTimeout(() => {
      void Promise.all([
        readDesk(signal),
        readLeads({ scope: "mine", more: { view: follow ? "follow_ups" : "all" }, offset, search }, signal),
      ]).then(([day, page]) => {
        if (signal.aborted) return;
        setDesk(day);
        setList(page);
      }).catch(() => { if (!signal.aborted) setFailed(true); });
    }, search ? 250 : 0);
    return () => { clearTimeout(timer); controller.abort(); };
  }, [follow, offset, search, reload]);
  return (
    <section className={css.page}>
      <h1>{follow ? "Follow-ups" : "Leads"}</h1>
      <label className={css.form}>
        Search leads
        <input type="search" value={search} onChange={event => {
          setList(undefined);
          setOffset(0);
          setSearch(event.target.value);
        }} />
      </label>
      {failed ? <div role="alert">Couldn’t update leads. Check your connection.
        <Button onClick={() => refresh(n => n + 1)}>Try again</Button>
      </div> : !list && <p role="status">Loading leads…</p>}
      {list && !list.leads.length && <p>{follow ? "No follow-ups due." : "No leads found."}</p>}
      <div className={css.card}>
        {list?.leads.map(lead => (
          <a className={css.row} key={lead.lead_id} data-lead-row={lead.lead_id}
            href={"/leads?lead=" + encodeURIComponent(lead.lead_id)}>
            <span className={css.info}>
              <strong>{lead.name}</strong>
              <small>{[lead.stage_label, lead.why].filter(Boolean).join(" · ")}</small>
              {lead.next_action_at && <time>{new Date(lead.next_action_at).toLocaleString()}</time>}
            </span>
            <ChevronRight aria-hidden size={20} />
          </a>
        ))}
      </div>
      {offset > 0 && <Button onClick={() => setOffset(0)}>First page</Button>}
      {list?.next_offset != null && <Button onClick={() => setOffset(list.next_offset ?? 0)}>Next page</Button>}
      {desk && id && UUID_RE.test(id) && <LeadSheet leadId={id} me={desk.me}
        onClose={() => window.location.replace("/leads")} onChanged={() => refresh(n => n + 1)} />}
    </section>
  );
}

function PhoneSettings() {
  const { signOut, signingOut, error } = useSalesXraySignOut("/login");
  const theme = useTheme();
  return (
    <section className={css.page}>
      <h1>Settings</h1>
      <p>This version does not read your phone's call history. If you called outside the app, open the lead and log the call by hand.</p>
      <p>Usage analytics and crash reporting are off in this version.</p>
      {theme && <Button onClick={() => theme.setPreference(theme.resolved === "dark" ? "light" : "dark")}>
        {theme.resolved === "dark" ? "Use light theme" : "Use dark theme"}
      </Button>}
      <div className={css.card}>
        <a className={css.row} href="/organisation/invites">Join with an invitation</a>
        <a className={css.row} href="/privacy">Privacy policy</a>
        <a className={css.row} href="/help/your-data">Help and your data</a>
        <DeleteAccountRow rows />
      </div>
      <Button disabled={signingOut} onClick={() => void signOut()}>Sign out</Button>
      {error && <p role="alert">{error}</p>}
    </section>
  );
}

export function DialerPages() {
  const access = useWorkspaceAccess();
  const path = usePathname()?.replace(/\/$/, "");
  if (access?.status !== "ready" || access.confirmed === false || !access.authenticated || !access.context)
    return <p role="status">Checking your company…</p>;
  const company = access.workspaces?.find(item => item.tenant_id === access.context?.tenantId);
  if (company?.kind !== "organisation" || !company.sales_xray_enabled) return null;
  const follow = path === "/leads" && new URLSearchParams(window.location.search).get("view") === "follow_ups";
  const active = path === "/settings" ? 3 : follow ? 2 : path === "/leads" ? 1 : 0;
  return (
    <div className={shell.shell} style={{ gridTemplateColumns: "minmax(0, 1fr)" }} data-lightbox-shell="" data-authenticated="true" data-mobile-fit="false">
      <div className={shell.content} data-shell-content="">
        <header className={shell.mobileBar}><strong>{company.name}</strong></header>
        <main id="main-content" className={shell.main}>
          <div className={shell.pageSlot} data-page-slot="">
            {path === "/leads" ? <Leads follow={follow} /> : path === "/settings" ? <PhoneSettings /> :
              <CompanyCalls week={path === "/analysis/calls" || path === "/calls"} />}
          </div>
        </main>
      </div>
      <nav className={shell.bottomNav} style={{ display: "grid", gridAutoFlow: "column" }} aria-label="Company navigation">
        {tabs.map(([href, name, Icon], index) => (
          <a key={href} href={href} className={shell.bottomLink} aria-label={name}
            aria-current={active === index ? "page" : undefined}>
            <Icon size={20} aria-hidden /><span className={shell.tabPill} aria-hidden />
          </a>
        ))}
      </nav>
      <AfterCallGuard openLead={href => window.location.assign(href)} />
    </div>
  );
}
