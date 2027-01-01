import CallKit
import CryptoKit
import UIKit
import WebKit

final class PhoneTools: NSObject, WKScriptMessageHandlerWithReply, CXCallObserverDelegate {
    private weak var web: WKWebView?
    private var observer: CXCallObserver?
    private var pending: CallReturn?
    private var owner: String?
    private var document = UUID()
    private var busy = false
    private weak var prompt: UIAlertController?
    private var now: Int { Int(Date().timeIntervalSince1970 * 1000) }

    func install(on web: WKWebView) {
        self.web = web
        web.configuration.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "SXTools")
        web.configuration.userContentController.addScriptMessageHandler(self, contentWorld: .defaultClient, name: "SXChoice")
        NotificationCenter.default.addObserver(self, selector: #selector(resumed),
            name: UIApplication.didBecomeActiveNotification, object: nil)
    }

    func reset() {
        prompt?.dismiss(animated: false)
        observer?.setDelegate(nil, queue: nil)
        observer = nil
        pending = nil
        owner = nil
        document = UUID()
        busy = false
    }

    // Persist only the choice, scoped to this seller and company across sessions.
    private func preference(_ owner: String, set enabled: Bool? = nil) -> Bool? {
        guard let ids = try? JSONDecoder().decode([String].self, from: Data(owner.utf8)), ids.count == 3,
              let key = try? JSONEncoder().encode(Array(ids.prefix(2))),
              let dir = try? FileManager.default.url(for: .applicationSupportDirectory, in: .userDomainMask,
                                                     appropriateFor: nil, create: true) else { return nil }
        let digest = SHA256.hash(data: key).map { String(format: "%02x", $0) }.joined()
        let file = dir.appendingPathComponent("call-question-" + digest)
        if let enabled {
            do { try Data([enabled ? 1 : 0]).write(to: file, options: [.atomic, .completeFileProtection]) }
            catch { return nil }
        }
        guard let data = try? Data(contentsOf: file) else { return nil }
        return data == Data([1])
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        let origin = message.frameInfo.securityOrigin
        guard let web, message.webView === web,
              CallReturn.trusted(main: message.frameInfo.isMainFrame, scheme: origin.protocol,
                                 host: origin.host, port: origin.port),
              let body = message.body as? [String: Any], let method = body["method"] as? String,
              (method == "question") == (message.name == "SXChoice")
        else { replyHandler(nil, "unavailable"); return }
        pending?.expire(at: now)
        if pending?.discarded == true { reset() }
        let current = document
        switch method {
        case "call":
            // Consume duplicates and cancellations. An unhandled reply would retry via tel.
            replyHandler(["opened": true], nil)
            guard let lead = body["lead"] as? String, !lead.isEmpty, lead.utf8.count <= 256,
                  let number = body["number"] as? String, let target = CallReturn.destination(number),
                  UIApplication.shared.applicationState == .active, !busy, pending == nil else { return }
            busy = true
            web.evaluateJavaScript(CompanyPhone.prepareCall) { [weak self] value, _ in
                guard let self, self.document == current else { return }
                if !UIApplication.shared.canOpenURL(target) {
                    self.unavailable()
                    return
                }
                guard let scope = value as? String else {
                    self.dial(target, lead: lead, owner: nil)
                    return
                }
                if let enabled = self.preference(scope) {
                    self.dial(target, lead: lead, owner: enabled ? scope : nil)
                } else {
                    self.ask(target, lead: lead, scope: scope)
                }
            }
        case "question":
            let enabled = body["enabled"] as? Bool
            if enabled == false { reset() }
            let request = document
            web.evaluateJavaScript(CompanyPhone.callScope) { [weak self] value, _ in
                guard let self, self.document == request, let scope = value as? String else {
                    replyHandler(nil, nil)
                    return
                }
                let choice = self.preference(scope, set: enabled)
                replyHandler(choice ?? false, nil)
            }
        case "status": replyHandler(["recorder": false], nil)
        case "recordStop":
            reset()
            replyHandler(nil, nil)
        default:
            // No saved call or timestamps for the page to retrieve.
            replyHandler(nil, nil)
        }
    }

    private func ask(_ url: URL, lead: String, scope: String) {
        guard let root = web?.window?.rootViewController, root.presentedViewController == nil else {
            reset()
            return
        }
        let current = document
        let sheet = UIAlertController(title: "Ask after calls?", message: CompanyPhone.explanation, preferredStyle: .alert)
        for (name, enabled) in [("Call and ask", true), ("Call without asking", false)] {
            sheet.addAction(UIAlertAction(title: name, style: .default) { [weak self] _ in
                self?.web?.evaluateJavaScript(CompanyPhone.callScope) { [weak self] value, _ in
                    guard let self, self.document == current else { return }
                    guard value as? String == scope else { self.reset(); return }
                    let allowed = self.preference(scope, set: enabled) == true
                    self.dial(url, lead: lead, owner: allowed ? scope : nil)
                }
            })
        }
        sheet.addAction(UIAlertAction(title: "Cancel", style: .cancel) { [weak self] _ in self?.reset() })
        prompt = sheet
        root.present(sheet, animated: true)
    }

    private func dial(_ url: URL, lead: String, owner: String?) {
        guard UIApplication.shared.applicationState == .active else { reset(); return }
        let current = document
        if let owner {
            let calls = CXCallObserver()
            if calls.calls.isEmpty {
                self.owner = owner
                pending = CallReturn(lead: lead, now: now)
                observer = calls
                calls.setDelegate(self, queue: .main)
                expire(after: CallReturn.matchWindow + 1, for: calls)
                expire(after: CallReturn.maxAge + 1, for: calls)
            }
        }
        UIApplication.shared.open(url, options: [:]) { [weak self] success in
            guard let self, self.document == current else { return }
            self.busy = false
            if !success { self.unavailable(); return }
            self.pending?.opened(success)
            self.deliver()
        }
    }

    private func unavailable() {
        reset()
        let alert = UIAlertController(title: "Phone is unavailable",
            message: "You can still choose Log a call on this lead.", preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default))
        prompt = alert
        web?.window?.rootViewController?.present(alert, animated: true)
    }

    private func expire(after milliseconds: Int, for calls: CXCallObserver) {
        DispatchQueue.main.asyncAfter(deadline: .now() + .milliseconds(milliseconds)) { [weak self, weak calls] in
            guard let self, let calls, self.observer === calls else { return }
            self.deliver()
        }
    }

    func callObserver(_ callObserver: CXCallObserver, callChanged call: CXCall) {
        guard observer === callObserver else { return }
        pending?.changed(call.uuid, outgoing: call.isOutgoing, ended: call.hasEnded, now: now)
        deliver()
    }

    @objc private func resumed() {
        guard let observer else { return }
        pending?.returned(active: Set(observer.calls.filter { !$0.hasEnded }.map(\.uuid)), now: now)
        deliver()
    }

    private func deliver() {
        pending?.expire(at: now)
        if pending?.discarded == true { reset(); return }
        guard pending?.ready == true, UIApplication.shared.applicationState == .active,
              let owner, let web, let observer else { return }
        let clear = !observer.calls.contains { !$0.hasEnded }
        reset()
        guard clear else { return }
        web.callAsyncJavaScript(CompanyPhone.dispatchCall, arguments: ["owner": owner],
                                in: nil, in: .page) { _ in }
    }
}
