import Foundation

enum CompanyPhone {
    // Preserve WebKit's own tokens but replace the shared shell's version before the first request.
    static func applicationName(_ existing: String?, version: String) -> String {
        let other = (existing ?? "").split(separator: " ").filter {
            !$0.hasPrefix("SalesXrayApp/") && !$0.hasPrefix("SalesXrayCompany/")
        }
        return (other.map(String.init) + ["SalesXrayApp/\(version)", "SalesXrayCompany/1"]).joined(separator: " ")
    }

    // Match the page's last-access.ts snapshot. This only discards stale UI
    // state. Membership and access to each lead are checked by the server.
    static let callScope = """
    (() => {
      if (location.origin !== "https://app.salesxray.in") return null;
      try {
        const { at, choices } = JSON.parse(localStorage.getItem("sx.last-access"));
        const age = Date.now() - at;
        if (!Number.isSafeInteger(at) || age < -60000 || age >= 86400000) return null;
        const { person_id: person, session_id: session, selected_tenant_id: tenant, workspaces } = choices;
        if (typeof person !== 'string' || !person || typeof tenant !== 'string' || !tenant ||
            typeof session !== 'string' || !session || !Array.isArray(workspaces) ||
            !workspaces.some(w => w.tenant_id === tenant && w.kind === 'organisation' && w.sales_xray_enabled === true)) return null;
        return JSON.stringify([person, tenant, session]);
      } catch { return null; }
    })()
    """

    static let explanation = "After you tap Call, Sales XRay watches for a call to start and end so it can ask how it went."

    // Keep only a reference to the manual form's button in this document.
    // Its removal on navigation or a lead switch invalidates the handoff.
    static let prepareCall = """
    (() => {
      const owner = \(callScope);
      const buttons = document.querySelectorAll('[data-sx-feature="lead_log_call"]');
      if (!owner || buttons.length !== 1 || !buttons[0].getClientRects().length) return null;
      window.sxReturnButton = buttons[0];
      return owner;
    })()
    """

    static let dispatchCall = """
    const button = window.sxReturnButton;
    delete window.sxReturnButton;
    if (!button?.isConnected || !button.getClientRects().length || (\(callScope)) !== owner) return false;
    button.click();
    return true;
    """

    static let settings = """
    (() => {
      if (location.origin !== "https://app.salesxray.in") return;
      const channel = window.webkit.messageHandlers.SXChoice;
      const update = async () => {
        const old = document.getElementById('sx-call-question');
        const title = document.querySelector('main h1');
        if (location.pathname.replace(/[/]$/, '') !== '/settings' || !title) {
          old?.remove();
          return;
        }
        if (old) return;
        const label = document.createElement('label');
        label.id = 'sx-call-question';
        label.style.cssText = 'display:flex;gap:12px;align-items:center;padding:12px 0;line-height:1.5';
        const input = document.createElement('input');
        input.type = 'checkbox';
        input.setAttribute('role', 'switch');
        input.style.cssText = 'flex:none;width:28px;height:28px;accent-color:var(--sx-accent-ink)';
        input.disabled = true;
        label.append(input, document.createTextNode('\(explanation)'));
        const card = document.querySelector('main aside[aria-label="Logging a call"] p');
        if (card) {
          card.style.display = 'block';
          card.replaceChildren(label, document.createTextNode('You can also open a lead and choose Log a call.'));
        } else {
          title.after(label);
        }
        const show = value => { input.checked = value === true; input.disabled = value == null; };
        input.onchange = async event => {
          if (!event.isTrusted) return;
          input.disabled = true;
          show(await channel.postMessage({method:'question', enabled:input.checked}));
        };
        show(await channel.postMessage({method:'question'}));
      };
      new MutationObserver(update).observe(document, {childList:true, subtree:true});
      window.addEventListener('pageshow', update);
    })();
    """

    // The company pages use same-site assets. Provider authentication runs
    // separately in the system sheet. Apply before the first remote load.
    static let contentRules = """
    [
      {"trigger":{"url-filter":".*","load-type":["third-party"]},"action":{"type":"block"}},
      {"trigger":{"url-filter":"/v1/telemetry"},"action":{"type":"block"}},
      {"trigger":{"url-filter":"/analytics/"},"action":{"type":"block"}},
      {"trigger":{"url-filter":"/clarity/"},"action":{"type":"block"}},
      {"trigger":{"url-filter":"/replay/"},"action":{"type":"block"}},
      {"trigger":{"url-filter":"/tracking/"},"action":{"type":"block"}}
    ]
    """

    // Next also routes through the history API, without a WKNavigationAction.
    static let navigation = """
    (() => {
      if (location.origin !== "https://app.salesxray.in") return;
      const pages = new Set(\(SignInRules.pages.sorted()));
      function allowed(raw) {
        const url = new URL(raw, location.href);
        return url.origin === location.origin && !url.username && !url.password &&
          pages.has(url.pathname.replace(/[/]$/, '') || '/');
      }
      for (const key of ['pushState', 'replaceState']) {
        const original = history[key];
        history[key] = function(state, title, url) {
          if (url != null && !allowed(url)) return;
          return original.apply(this, arguments);
        };
      }
      document.addEventListener('click', event => {
        const link = event.target.closest?.('a[href]');
        if (!link || allowed(link.href) || ['mailto:', 'tel:'].includes(link.protocol)) return;
        if (link.origin === location.origin && /^[/]v1[/]auth[/](google|apple|facebook)[/]start$/.test(link.pathname)) return;
        event.preventDefault();
        event.stopImmediatePropagation();
      }, true);
      // Keep the compact view even if a workspace enables more website areas.
      const fetchPage = window.fetch;
      window.fetch = async function(input, options) {
        const response = await fetchPage.call(this, input, options);
        const url = new URL(input.url || input, location.href);
        if (url.origin !== location.origin || url.pathname !== '/v1/me/company-access' || !response.ok)
          return response;
        const entry = await response.clone().json();
        if (entry.expanded_areas !== true) return response;
        entry.expanded_areas = false;
        return new Response(JSON.stringify(entry), {status:response.status, headers:{'Content-Type':'application/json'}});
      };
    })();
    """

    // No general message channel. The state is constant, so there are no change events.
    static let healthScript = """
    (() => {
      if (location.origin !== "https://app.salesxray.in") return;
      const unsupported = () => ({
        v: 1, state: "unsupported", lastCheckedAt: null, lastLoggedAt: null,
        waiting: 0, sim: "single", sims: []
      });
      window.SXPhone = Object.freeze({
        callLogHealth: unsupported, chooseSim: unsupported, checkCallsNow: unsupported
      });
    })();
    """
}
