import Foundation
import CryptoKit

struct ShareCandidate: Equatable {
    let leadID: UUID
    let name: String
    let callID: UUID?
    let time: Date?
}

enum ShareRules {
    static let maxBytes: Int64 = 100 * 1024 * 1024
    static let origin: String = {
        let configured = Bundle.main.object(forInfoDictionaryKey: "SXShareOrigin") as? String ?? "https://salesxray.authorityclosers.com"
        let allowed = ["https://salesxray.authorityclosers.com", "https://app.salesxray.in", "https://salesxray-staging.authorityclosers.com", "https://salesxray-dev.authorityclosers.com"]
        return allowed.contains(configured) ? configured : ""
    }()
    static func accepts(_ url: URL, bytes: Int64) -> Bool {
        ["m4a", "caf", "wav"].contains(url.pathExtension.lowercased()) && bytes > 0 && bytes <= maxBytes
    }
    static func nearest(_ calls: [ShareCandidate], to time: Date) -> ShareCandidate? {
        let nearby = calls.filter { $0.time.map { abs($0.timeIntervalSince(time)) <= 7200 } ?? false }
            .sorted {
                let a = abs($0.time!.timeIntervalSince(time)), b = abs($1.time!.timeIntervalSince(time))
                return a == b ? ($0.callID?.uuidString ?? "") < ($1.callID?.uuidString ?? "") : a < b
            }
        // Equal-distance calls need a deliberate choice.
        if nearby.count > 1 && abs(nearby[0].time!.timeIntervalSince(time)) == abs(nearby[1].time!.timeIntervalSince(time)) { return nil }
        return nearby.first
    }
    static func id(_ input: String) -> String {
        var bytes = Array(SHA256.hash(data: Data(input.utf8)).prefix(16))
        bytes[6] = (bytes[6] & 0x0f) | 0x50
        bytes[8] = (bytes[8] & 0x3f) | 0x80
        return UUID(uuid: (bytes[0], bytes[1], bytes[2], bytes[3], bytes[4], bytes[5], bytes[6], bytes[7], bytes[8], bytes[9], bytes[10], bytes[11], bytes[12], bytes[13], bytes[14], bytes[15])).uuidString.lowercased()
    }
    static func hash(_ url: URL) throws -> String {
        let file = try FileHandle(forReadingFrom: url)
        defer { try? file.close() }
        var hash = SHA256(), count: Int64 = 0
        while let data = try file.read(upToCount: 65536), !data.isEmpty {
            count += Int64(data.count)
            guard count <= maxBytes else { throw ShareError.message("Choose a recording up to 100 MB.") }
            hash.update(data: data)
        }
        return hash.finalize().map { String(format: "%02x", $0) }.joined()
    }
    static func date(_ value: String) -> Date? {
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return formatter.date(from: value) ?? ISO8601DateFormatter().date(from: value)
    }
}

enum ShareError: LocalizedError {
    case message(String)
    var errorDescription: String? { if case .message(let message) = self { return message }; return nil }
}
