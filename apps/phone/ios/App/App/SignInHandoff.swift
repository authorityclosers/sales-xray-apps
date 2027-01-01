import AuthenticationServices
import Capacitor
import UIKit
import WebKit

/// The app's view controller: Capacitor's, plus the sign-in hand-off and quiet cancels.
final class MainViewController: CAPBridgeViewController {

    private let phone = PhoneTools()
    private var quieter: QuietCancelledLoads?
    private var pendingAppLink: URL?

    override func webView(with frame: CGRect, configuration: WKWebViewConfiguration) -> WKWebView {
        let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "1.0"
        configuration.applicationNameForUserAgent = CompanyPhone.applicationName(
            configuration.applicationNameForUserAgent, version: version
        )
        configuration.userContentController.addUserScript(WKUserScript(
            source: CompanyPhone.healthScript + "\n" + CompanyPhone.navigation, injectionTime: .atDocumentStart, forMainFrameOnly: true
        ))
        configuration.userContentController.addUserScript(WKUserScript(
            source: CompanyPhone.settings, injectionTime: .atDocumentEnd, forMainFrameOnly: true, in: .defaultClient
        ))
        return super.webView(with: frame, configuration: configuration)
    }

    func openAppLink(_ url: URL) {
        guard SignInRules.isAppLink(url) else { return }
        pendingAppLink = url
        if let web = webView {
            pendingAppLink = nil
            web.load(URLRequest(url: url))
        }
    }

    override func capacitorDidLoad() {
        super.capacitorDidLoad()
        bridge?.registerPluginInstance(SignInHandoffPlugin())
        if let url = pendingAppLink { openAppLink(url) }
        if let web = webView, let capacitor = web.navigationDelegate {
            phone.install(on: web)
            let wrapper = QuietCancelledLoads(capacitor, phone: phone)
            quieter = wrapper
            web.navigationDelegate = wrapper
        }
    }
}

/// Opens Sales Xray sign-in starts (Google, Facebook, Apple) in an
/// ASWebAuthenticationSession and redeems the code in the app (SignInRules).
@objc(SignInHandoffPlugin)
final class SignInHandoffPlugin: CAPPlugin, CAPBridgedPlugin, ASWebAuthenticationPresentationContextProviding {

    let identifier = "SignInHandoffPlugin"
    let jsName = "SignInHandoff"
    let pluginMethods: [CAPPluginMethod] = []

    private var session: ASWebAuthenticationSession?

    override func shouldOverrideLoad(_ navigationAction: WKNavigationAction) -> NSNumber? {
        guard navigationAction.targetFrame?.isMainFrame ?? true,
              let url = navigationAction.request.url,
              SignInRules.isStart(url)
        else { return nil }
        DispatchQueue.main.async { self.begin(url) }
        return true
    }

    private func begin(_ start: URL) {
        guard session == nil, let origin = SignInRules.origin(of: start) else { return }
        let flow = SignInRules.flow(ofStart: start)
        let verifier = SignInRules.newVerifier()
        guard let url = SignInRules.withChallenge(start, challenge: SignInRules.challenge(for: verifier)) else {
            report(origin: origin, flow: flow, result: "failed")
            return
        }
        let auth = ASWebAuthenticationSession(url: url, callbackURLScheme: SignInRules.returnScheme) { [weak self] callback, error in
            DispatchQueue.main.async {
                self?.session = nil
                self?.finish(callback: callback, error: error, origin: origin, flow: flow, verifier: verifier)
            }
        }
        auth.presentationContextProvider = self
        session = auth
        if !auth.start() {
            session = nil
            report(origin: origin, flow: flow, result: "unavailable")
        }
    }

    private func finish(callback: URL?, error: Error?, origin: String, flow: String?, verifier: String) {
        // Closed by the person, or nothing came back: the page shows its message (as on Android).
        guard error == nil, let callback, let outcome = SignInRules.outcome(of: callback) else {
            report(origin: origin, flow: flow, result: "failed")
            return
        }
        switch outcome {
        case .code(let code):
            guard let web = bridge?.webView, let target = URL(string: origin + SignInRules.exchangePath) else { return }
            var request = URLRequest(url: target)
            request.httpMethod = "POST"
            request.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
            request.httpBody = SignInRules.exchangeBody(code: code, verifier: verifier)
            web.load(request)
        case .result(let result, let returnedFlow):
            report(origin: origin, flow: returnedFlow ?? flow, result: result)
        }
    }

    private func report(origin: String, flow: String?, result: String) {
        guard let web = bridge?.webView, let url = SignInRules.completeURL(origin: origin, flow: flow, result: result) else { return }
        web.load(URLRequest(url: url))
    }

    func presentationAnchor(for session: ASWebAuthenticationSession) -> ASPresentationAnchor {
        bridge?.webView?.window ?? ASPresentationAnchor()
    }
}

/// Capacitor shows its error page for every failed load, including loads that were only
/// cancelled (a link the phone opens elsewhere, a sign-in the app took over). This sits
/// in front of Capacitor's navigation delegate and drops just those.
final class QuietCancelledLoads: NSObject, WKNavigationDelegate {

    private let inner: WKNavigationDelegate

    private let phone: PhoneTools

    init(_ inner: WKNavigationDelegate, phone: PhoneTools) {
        self.phone = phone
        self.inner = inner
        super.init()
    }

    private var protectedLoads = false

    private func checkpoint(_ name: String) {
        #if targetEnvironment(simulator)
        guard CommandLine.arguments.contains("--check-company-phone") else { return }
        let marker = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("company-phone-" + name)
        try? Data().write(to: marker)
        #endif
    }

    func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = action.request.url, action.targetFrame?.isMainFrame != false else {
            decisionHandler(.cancel)
            return
        }
        if url.scheme == "capacitor" && url.host == "localhost" && url.path == "/offline.html" {
            decisionHandler(.allow)
            return
        }
        if action.navigationType == .linkActivated, url.scheme == "mailto" || url.scheme == "tel" {
            decisionHandler(.cancel)
            UIApplication.shared.open(url)
            return
        }
        guard SignInRules.allowsNavigation(url) else {
            checkpoint("route-blocked")
            decisionHandler(.cancel)
            return
        }
        if url.path == "/help", let help = URL(string: "/help/your-data", relativeTo: url) {
            decisionHandler(.cancel)
            webView.load(URLRequest(url: help.absoluteURL))
            return
        }
        if action.targetFrame == nil {
            decisionHandler(.cancel)
            webView.load(action.request)
            return
        }
        let proceed = {
            self.inner.webView?(webView, decidePolicyFor: action, decisionHandler: decisionHandler)
        }
        if protectedLoads { _ = proceed(); return }
        WKContentRuleListStore.default().compileContentRuleList(forIdentifier: "company-phone",
            encodedContentRuleList: CompanyPhone.contentRules) { rules, _ in
            guard let rules else {
                decisionHandler(.cancel)
                self.checkpoint("rules-failed")
                if let offline = URL(string: "capacitor://localhost/offline.html") {
                    webView.load(URLRequest(url: offline))
                }
                return
            }
            webView.configuration.userContentController.add(rules)
            self.protectedLoads = true
            self.checkpoint("protected")
            _ = proceed()
        }
    }

    #if targetEnvironment(simulator)
    // Check the installed WebKit bridge as well as the standalone rules. Only
    // fixed checkpoints leave the page, never its URL, content or credentials.
    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        checkpoint("finished")
        inner.webView?(webView, didFinish: navigation)
        guard CommandLine.arguments.contains("--check-company-phone"),
              let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String else { return }
        webView.callAsyncJavaScript("""
            const status = await window.webkit.messageHandlers.SXTools.postMessage({ method: 'status' });
            return location.origin === 'https://app.salesxray.in' &&
                   navigator.userAgent.includes(expected) &&
                   window.SXPhone.callLogHealth().state === 'unsupported' &&
                   !window.SXPhone.postMessage && status.recorder === false;
            """, arguments: ["expected": CompanyPhone.applicationName(nil, version: version)],
            in: nil, in: .page) { result in
                guard case .success(let value) = result, value as? Bool == true else { return }
                self.checkpoint("ok")
            }
    }
    #endif

    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
        checkpoint("committed")
        phone.reset()
        inner.webView?(webView, didCommit: navigation)
    }

    override func responds(to selector: Selector!) -> Bool {
        super.responds(to: selector) || (inner as AnyObject).responds(to: selector)
    }

    override func forwardingTarget(for selector: Selector!) -> Any? {
        (inner as AnyObject).responds(to: selector) ? inner : super.forwardingTarget(for: selector)
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        let failure = error as NSError
        if SignInRules.isCancelledLoad(domain: failure.domain, code: failure.code) { return }
        checkpoint("load-failed")
        inner.webView?(webView, didFailProvisionalNavigation: navigation, withError: error)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        let failure = error as NSError
        if SignInRules.isCancelledLoad(domain: failure.domain, code: failure.code) { return }
        checkpoint("load-failed")
        inner.webView?(webView, didFail: navigation, withError: error)
    }
}
