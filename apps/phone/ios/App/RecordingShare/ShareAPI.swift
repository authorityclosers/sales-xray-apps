import Foundation

/// Same acquisition + lead attachment path as Android. No redirects, cookie persistence or audio logging.
final class ShareAPI: NSObject, URLSessionTaskDelegate {
    private let cookies: [HTTPCookie]
    private let configuration: URLSessionConfiguration
    private lazy var session = URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    private(set) var identity: String?
    init(cookies: [HTTPCookie], configuration: URLSessionConfiguration = .ephemeral) {
        self.cookies = cookies; self.configuration = configuration
        configuration.httpCookieStorage = nil; configuration.httpShouldSetCookies = false
        configuration.urlCache = nil; configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 90; configuration.timeoutIntervalForResource = 180
        super.init()
    }
    func close() { session.invalidateAndCancel() }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse, newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    private func request(_ method: String, _ path: String) throws -> URLRequest {
        guard path.hasPrefix("/v1/"), !path.contains(".."), let url = URL(string: ShareRules.origin + path) else { throw ShareError.message("Could not open Sales X-Ray.") }
        var request = URLRequest(url: url)
        request.httpMethod = method
        for (key, value) in HTTPCookie.requestHeaderFields(with: cookies) { request.setValue(value, forHTTPHeaderField: key) }
        request.setValue(ShareRules.origin, forHTTPHeaderField: "Origin")
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("SalesXrayApp/1.0 (ios-share)", forHTTPHeaderField: "User-Agent")
        if let identity { request.setValue(identity, forHTTPHeaderField: "X-Auto-Capture-Identity") }
        return request
    }
    private func decoded(_ data: Data, _ response: URLResponse) throws -> [String: Any] {
        guard let response = response as? HTTPURLResponse else { throw ShareError.message("Check your connection and try again.") }
        guard (200..<300).contains(response.statusCode) else {
            if response.statusCode == 401 { throw ShareError.message("Open Sales X-Ray and sign in, then share again.") }
            if response.statusCode == 403 { throw ShareError.message("Check your workspace and contact profile in Sales X-Ray.") }
            if response.statusCode == 409 { throw ShareError.message("This recording could not be added. Check the call, workspace and upload consent in Sales X-Ray.") }
            throw ShareError.message("The recording was not uploaded. Try again when connected.")
        }
        guard data.count <= 2 * 1024 * 1024 else { throw ShareError.message("Could not read the server reply.") }
        return data.isEmpty ? [:] : (try JSONSerialization.jsonObject(with: data) as? [String: Any] ?? [:])
    }
    func json(_ method: String, _ path: String, body: [String: Any]? = nil, key: String? = nil, missingOK: Bool = false) async throws -> [String: Any]? {
        var req = try request(method, path)
        if let body { req.httpBody = try JSONSerialization.data(withJSONObject: body); req.setValue("application/json", forHTTPHeaderField: "Content-Type") }
        if let key { req.setValue(key, forHTTPHeaderField: "Idempotency-Key") }
        let (data, response) = try await session.data(for: req)
        if missingOK && (response as? HTTPURLResponse)?.statusCode == 404 { return nil }
        return try decoded(data, response)
    }
    func bind() async throws {
        let book = try await json("GET", "/v1/lead-desk/phone-book") ?? [:]
        guard book["organisation_workspace"] as? Bool == true, let tenant = book["tenant_id"] as? String,
            let person = book["person_id"] as? String, UUID(uuidString: tenant) != nil, UUID(uuidString: person) != nil else {
            throw ShareError.message("Choose your sales workspace in Sales X-Ray, then share again.")
        }
        identity = tenant + ":" + person
    }
    func calls() async throws -> [ShareCandidate] {
        var path = "/v1/lead-desk/activity?day=recent&kind=call", result: [ShareCandidate] = []
        for _ in 0..<10 {
            try Task.checkCancellation()
            let page = try await json("GET", path) ?? [:]
            for item in page["items"] as? [[String: Any]] ?? [] {
                guard let lead = (item["lead_id"] as? String).flatMap(UUID.init(uuidString:)),
                    let call = (item["event_id"] as? String).flatMap(UUID.init(uuidString:)),
                    let name = item["lead_name"] as? String, let event = item["event"] as? [String: Any],
                    event["recording"] as? Bool != true, event["simulated"] as? Bool != true,
                    let at = (event["at"] as? String).flatMap(ShareRules.date) else { continue }
                result.append(ShareCandidate(leadID: lead, name: name, callID: call, time: at))
            }
            guard let before = page["next_before"] as? String, let encoded = before.addingPercentEncoding(withAllowedCharacters: .alphanumerics) else { break }
            path = "/v1/lead-desk/activity?day=recent&kind=call&before=" + encoded
        }
        return result
    }
    func leads(_ search: String) async throws -> [ShareCandidate] {
        let query = search.addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        let page = try await json("GET", "/v1/lead-desk/leads?scope=mine&search=" + query) ?? [:]
        return (page["leads"] as? [[String: Any]] ?? []).compactMap {
            guard let id = ($0["lead_id"] as? String).flatMap(UUID.init(uuidString:)), let name = $0["name"] as? String else { return nil }
            return ShareCandidate(leadID: id, name: name, callID: nil, time: nil)
        }
    }
    func upload(_ file: URL, candidate: ShareCandidate) async throws {
        guard let identity else { throw ShareError.message("Open Sales X-Ray and choose your workspace first.") }
        let size = (try file.resourceValues(forKeys: [.fileSizeKey])).fileSize ?? 0
        guard ShareRules.accepts(file, bytes: Int64(size)) else { throw ShareError.message("Share an m4a, caf or wav recording up to 100 MB.") }
        let consent = try await json("GET", "/v1/sales-xray/call-ai/auto-analysis") ?? [:]
        let policy = try await json("GET", "/v1/conversation/acquisition/upload-policy") ?? [:]
        guard consent["state"] as? String == "on", consent["can_start"] as? Bool == true,
            let terms = policy["policy_sha256"] as? String, consent["terms_sha256"] as? String == terms else {
            throw ShareError.message("In Sales X-Ray, turn on Analyse my calls automatically in Settings → Privacy, then share again.")
        }
        let hash = try ShareRules.hash(file)
        let sid = ShareRules.id(identity + ":ios-share:" + candidate.leadID.uuidString + ":" + (candidate.callID?.uuidString ?? "") + ":" + hash)
        let path = "/v1/conversation/acquisition/submissions/" + sid
        var progress = try await json("GET", path, missingOK: true)
        if progress == nil {
            var req = try request("PUT", path + "/source")
            req.setValue("application/octet-stream", forHTTPHeaderField: "Content-Type")
            req.setValue(String(size), forHTTPHeaderField: "Content-Length")
            req.setValue(hash, forHTTPHeaderField: "X-Source-Sha256")
            req.setValue("ios_share", forHTTPHeaderField: "X-Capture-Source")
            req.setValue(terms, forHTTPHeaderField: "X-Upload-Policy")
            req.setValue("standing", forHTTPHeaderField: "X-Upload-Consent")
            req.setValue(sid, forHTTPHeaderField: "Idempotency-Key")
            let (data, response) = try await session.upload(for: req, fromFile: file)
            progress = try decoded(data, response)
        }
        guard progress?["source_sha256"] as? String == hash else { throw ShareError.message("The recording could not be verified. Share it again.") }
        var body: [String: Any] = ["command_id": ShareRules.id(sid + ":attach"), "submission_id": sid]
        if let call = candidate.callID { body["call_event_id"] = call.uuidString }
        _ = try await json("POST", "/v1/lead-desk/leads/" + candidate.leadID.uuidString + "/recordings", body: body)
        // Standing consent makes the server progress analysis; completion here means upload+attach, never report-ready.
    }
}
