import WebKit

/// Refresh the extension's keychain session whenever the WebView signs in or signs out.
final class RecordingSessionBridge: NSObject, WKHTTPCookieStoreObserver {
    private let store: WKHTTPCookieStore
    init(_ store: WKHTTPCookieStore) {
        self.store = store
        super.init()
        store.add(self)
        cookiesDidChange(in: store)
    }
    func cookiesDidChange(in cookieStore: WKHTTPCookieStore) {
        cookieStore.getAllCookies { ShareSession.save($0) }
    }
    deinit { store.remove(self) }
}
