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
        const { person_id: person, selected_tenant_id: tenant, workspaces } = choices;
        if (typeof person !== 'string' || !person || typeof tenant !== 'string' || !tenant ||
            !Array.isArray(workspaces) ||
            !workspaces.some(w => w.tenant_id === tenant && w.kind === 'organisation')) return null;
        return JSON.stringify([person, tenant]);
      } catch { return null; }
    })()
    """

    static let dispatchCall = """
    if ((\(callScope)) !== owner) return false;
    window.dispatchEvent(new CustomEvent("sx-iphone", { detail: { call } }));
    return true;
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
