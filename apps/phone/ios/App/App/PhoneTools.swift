import CallKit
import UIKit
import WebKit

/// The lead sheet uses SXTools for call, lastCall and forgetCall. No audio methods.
final class PhoneTools: NSObject, WKScriptMessageHandlerWithReply, CXCallObserverDelegate {
    private weak var web: WKWebView?
    private var observer: CXCallObserver?
    private var pending: CallReturn?
    private var owner: String?
    private var document = UUID()
    private var sent = false
    private var now: Int { Int(Date().timeIntervalSince1970 * 1000) }

    func install(on web: WKWebView) {
        self.web = web
        web.configuration.userContentController.addScriptMessageHandler(self, contentWorld: .page, name: "SXTools")
        NotificationCenter.default.addObserver(self, selector: #selector(resumed),
            name: UIApplication.didBecomeActiveNotification, object: nil)
    }

    func reset() {
        observer?.setDelegate(nil, queue: nil)
        observer = nil
        pending = nil
        owner = nil
        document = UUID()
        sent = false
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage,
                               replyHandler: @escaping (Any?, String?) -> Void) {
        let origin = message.frameInfo.securityOrigin
        guard let web, message.webView === web,
              CallReturn.trusted(main: message.frameInfo.isMainFrame, scheme: origin.protocol,
                                 host: origin.host, port: origin.port),
              let body = message.body as? [String: Any], let method = body["method"] as? String
        else { replyHandler(nil, "unavailable"); return }
        pending?.expire(at: now)
        if pending?.discarded == true { reset() }
        let lead = body["lead"] as? String
        switch method {
        case "call":
            guard let lead, !lead.isEmpty, lead.utf8.count <= 256,
                  let number = body["number"] as? String, let target = CallReturn.destination(number),
                  UIApplication.shared.applicationState == .active,
                  pending == nil || pending?.endedMs != nil else {
                // The web client retries an unhandled request with a tel link. Consume
                // invalid and duplicate requests here so they can never dial twice.
                replyHandler(["opened": true], nil)
                return
            }
            let current = document
            web.evaluateJavaScript(CompanyPhone.callScope) { [weak self] value, _ in
                // The system dialler still works if the page has no saved scope.
                if let self, self.document == current, UIApplication.shared.applicationState == .active {
                    self.dial(target, lead: lead, owner: value as? String)
                }
                replyHandler(["opened": true], nil)
            }
        case "status":
            replyHandler(["recorder": false], nil)
        case "lastCall":
            guard let owner, pending?.result != nil else { replyHandler(nil, nil); return }
            let current = document
            web.evaluateJavaScript(CompanyPhone.callScope) { [weak self] value, _ in
                guard let self, self.document == current else { replyHandler(nil, nil); return }
                if value as? String != owner { self.reset() }
                replyHandler(self.pending?.result, nil)
            }
        case "recordStop":
            // The web app already sends this on logout (leaveIPhone).
            reset()
            replyHandler(nil, nil)
        case "forgetCall":
            if let lead, pending?.lead == lead, pending?.result != nil { reset() }
            replyHandler(nil, nil)
        default:
            replyHandler(nil, nil)
        }
    }

    private func dial(_ url: URL, lead: String, owner: String?) {
        reset()
        let calls = CXCallObserver()
        // Let the system handle a second line, without attributing either call.
        if let owner, calls.calls.isEmpty {
            self.owner = owner
            pending = CallReturn(lead: lead, now: now)
            observer = calls
            calls.setDelegate(self, queue: .main)
            expire(after: CallReturn.matchWindow + 1, for: calls)
            expire(after: CallReturn.maxAge + 1, for: calls)
        }
        UIApplication.shared.open(url, options: [:]) { [weak self, weak calls] success in
            guard let self, let calls, self.observer === calls else { return }
            self.pending?.opened(success)
            self.deliver()
        }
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
        guard let call = pending?.result, !sent, UIApplication.shared.applicationState == .active,
              let owner, let web, let observer else { return }
        observer.setDelegate(nil, queue: nil)
        sent = true
        expire(after: CallReturn.freshness + 1, for: observer)
        // Bind data as an argument. The page can also retrieve it until acknowledged.
        let current = document
        web.callAsyncJavaScript(CompanyPhone.dispatchCall, arguments: ["owner": owner, "call": call],
                                in: nil, in: .page) { [weak self] result in
            guard let self, self.document == current else { return }
            guard case .success(let delivered) = result, delivered as? Bool == true else {
                self.reset()
                return
            }
        }
    }
}
