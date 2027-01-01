import Foundation

enum CompanyPhone {
    // Preserve WebKit's own tokens but replace the shared shell's version before the first request.
    static func applicationName(_ existing: String?, version: String) -> String {
        let other = (existing ?? "").split(separator: " ").filter {
            !$0.hasPrefix("SalesXrayApp/") && !$0.hasPrefix("SalesXrayCompany/")
        }
        return (other.map(String.init) + ["SalesXrayApp/\(version)", "SalesXrayCompany/1"]).joined(separator: " ")
    }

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
