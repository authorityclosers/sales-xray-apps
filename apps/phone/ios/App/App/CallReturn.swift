import Foundation

/// A single handoff. Retain only the lead and a transient system call identifier.
/// A return to the foreground alone says nothing about whether a call happened.
struct CallReturn {
    static let matchWindow = 15_000
    static let maxAge = 4 * 60 * 60 * 1000
    static let freshness = 5 * 60 * 1000

    let lead: String
    let startedMs: Int
    private(set) var id: UUID?
    private(set) var endedMs: Int?
    private var accepted = false
    private(set) var discarded = false

    init(lead: String, now: Int) {
        self.lead = lead
        startedMs = now
    }

    static func destination(_ number: String) -> URL? {
        let digits = number.hasPrefix("+") ? number.dropFirst() : number[...]
        guard (3...15).contains(digits.utf8.count),
              digits.utf8.allSatisfy({ (48...57).contains($0) }) else { return nil }
        return URL(string: "tel:" + number)
    }

    static func trusted(main: Bool, scheme: String, host: String, port: Int) -> Bool {
        main && scheme == "https" && host == "app.salesxray.in" && (port == 0 || port == 443)
    }

    mutating func opened(_ success: Bool) {
        if success { accepted = true } else { discarded = true }
    }

    mutating func expire(at now: Int) {
        let age = now - startedMs
        if age < 0 || age > Self.maxAge || (id == nil && age > Self.matchWindow) {
            discarded = true
        }
        if let endedMs, now < endedMs || now - endedMs > Self.freshness { discarded = true }
    }

    mutating func changed(_ uuid: UUID, outgoing: Bool, ended: Bool, now: Int) {
        expire(at: now)
        guard !discarded else { return }
        if let id {
            guard uuid == id, outgoing else { discarded = true; return }
            if ended && endedMs == nil { endedMs = now }
            if !ended && endedMs != nil { discarded = true }
            return
        }
        guard outgoing, !ended else { discarded = true; return }
        id = uuid
    }

    mutating func returned(active: Set<UUID>, now: Int) {
        expire(at: now)
        guard let id, active == (endedMs == nil ? [id] : []) else {
            // A disappearance, cancellation or second line is inconclusive.
            discarded = true
            return
        }
    }

    var ready: Bool { accepted && !discarded && endedMs != nil }
}
