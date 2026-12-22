import UIKit
import Capacitor
import WebKit

class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }

        window = UIWindow(windowScene: windowScene)
        let page = MainViewController()
        window?.rootViewController = page
        window?.makeKeyAndVisible()
        if let window { OpeningCover.show(in: window, until: page.webView) }
        if let activity = connectionOptions.userActivities.first {
            openAppLink(activity)
        }

        SceneDelegateProxy.shared.scene(scene, willConnectTo: session, options: connectionOptions)
    }

    func scene(_ scene: UIScene, openURLContexts URLContexts: Set<UIOpenURLContext>) {
        SceneDelegateProxy.shared.scene(scene, openURLContexts: URLContexts)
    }

    func scene(_ scene: UIScene, continue userActivity: NSUserActivity) {
        if !openAppLink(userActivity) {
            SceneDelegateProxy.shared.scene(scene, continue: userActivity)
        }
    }

    @discardableResult
    private func openAppLink(_ activity: NSUserActivity) -> Bool {
        guard activity.activityType == NSUserActivityTypeBrowsingWeb,
              let url = activity.webpageURL,
              SignInRules.isAppLink(url),
              let controller = window?.rootViewController as? MainViewController else { return false }
        controller.openAppLink(url)
        return true
    }
}

/// The opening screen's colour and mark, kept over the page until its first load ends, so the app opens without a
/// white moment in between. It leaves after `longest` seconds even when the page is still loading.
final class OpeningCover: UIView {
    private static let longest: TimeInterval = 3
    private var loading: NSKeyValueObservation?

    static func show(in window: UIWindow, until web: WKWebView?) {
        guard let web, let colour = UIColor(named: "Opening") else { return }
        let cover = OpeningCover(frame: window.bounds)
        cover.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        cover.backgroundColor = colour
        cover.isUserInteractionEnabled = false
        let mark = UIImageView(image: UIImage(named: "OpeningMark"))
        mark.translatesAutoresizingMaskIntoConstraints = false
        cover.addSubview(mark)
        NSLayoutConstraint.activate([
            mark.centerXAnchor.constraint(equalTo: cover.centerXAnchor),
            mark.centerYAnchor.constraint(equalTo: cover.centerYAnchor),
        ])
        window.addSubview(cover)
        cover.loading = web.observe(\.isLoading, options: [.new]) { [weak cover] _, change in
            guard change.newValue == false else { return }
            DispatchQueue.main.async { cover?.leave() }
        }
        DispatchQueue.main.asyncAfter(deadline: .now() + longest) { [weak cover] in cover?.leave() }
    }

    private func leave() {
        guard loading != nil else { return }
        loading = nil
        UIView.animate(withDuration: 0.2, animations: { self.alpha = 0 }, completion: { _ in self.removeFromSuperview() })
    }
}
