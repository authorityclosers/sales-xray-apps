import Foundation
import Security

/// Session material stays in a shared, device-only, unlocked keychain item; never in preferences or logs.
enum ShareSession {
    private static var query: [String: Any] {
        var q: [String: Any] = [kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "salesxray.recording-share:" + ShareRules.origin, kSecAttrAccount as String: "session"]
        if let group = Bundle.main.object(forInfoDictionaryKey: "SXShareKeychainGroup") as? String, !group.contains("$(") {
            q[kSecAttrAccessGroup as String] = group
        }
        return q
    }
    static func save(_ cookies: [HTTPCookie]) {
        let now = Date()
        let applicable = cookies.filter {
            let domain = $0.domain.hasPrefix(".") ? String($0.domain.dropFirst()) : $0.domain
            let host = URL(string: ShareRules.origin)?.host ?? ""
            return !host.isEmpty && $0.isSecure && (domain == host || host.hasSuffix("." + domain)) &&
                ($0.expiresDate.map { $0 > now } ?? true) && (["/", "/v1", "/v1/"].contains($0.path))
        }
        let values = applicable.compactMap { $0.properties }.map { Dictionary(uniqueKeysWithValues: $0.map { ($0.key.rawValue, $0.value) }) }
        guard let data = try? PropertyListSerialization.data(fromPropertyList: ["saved": now, "cookies": values], format: .binary, options: 0) else { return }
        var q = query
        let status = SecItemUpdate(q as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if status == errSecItemNotFound {
            q[kSecValueData as String] = data
            q[kSecAttrAccessible as String] = kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            SecItemAdd(q as CFDictionary, nil)
        }
    }
    static func cookies() throws -> [HTTPCookie] {
        var q = query
        q[kSecReturnData as String] = true
        var result: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &result) == errSecSuccess, let data = result as? Data,
            let record = try PropertyListSerialization.propertyList(from: data, format: nil) as? [String: Any],
            let saved = record["saved"] as? Date, Date().timeIntervalSince(saved) < 86400,
            let values = record["cookies"] as? [[String: Any]] else {
            throw ShareError.message("Open Sales X-Ray and sign in, then share this recording again.")
        }
        let cookies = values.compactMap { HTTPCookie(properties: Dictionary(uniqueKeysWithValues: $0.map { (HTTPCookiePropertyKey($0.key), $0.value) })) }
            .filter { $0.expiresDate.map { $0 > Date() } ?? true }
        guard !cookies.isEmpty else { throw ShareError.message("Open Sales X-Ray and sign in, then share again.") }
        return cookies
    }
}
