import XCTest
import Foundation
#if canImport(ShareCore)
@testable import ShareCore
#endif

final class ShareRulesTests: XCTestCase {
    func testAllowedAudioAndLimits() {
        for ext in ["m4a", "CAF", "wav"] { XCTAssertTrue(ShareRules.accepts(URL(fileURLWithPath: "/synthetic." + ext), bytes: 20)) }
        XCTAssertFalse(ShareRules.accepts(URL(fileURLWithPath: "/synthetic.mp3"), bytes: 20))
        XCTAssertFalse(ShareRules.accepts(URL(fileURLWithPath: "/synthetic.wav"), bytes: 0))
        XCTAssertFalse(ShareRules.accepts(URL(fileURLWithPath: "/synthetic.wav"), bytes: ShareRules.maxBytes + 1))
    }
    func testNearestCallAndAmbiguity() {
        let at = Date(timeIntervalSince1970: 100000)
        let first = ShareCandidate(leadID: UUID(), name: "Asha Example", callID: UUID(), time: at.addingTimeInterval(-60))
        let second = ShareCandidate(leadID: UUID(), name: "Dev Example", callID: UUID(), time: at.addingTimeInterval(120))
        XCTAssertEqual(ShareRules.nearest([second, first], to: at), first)
        XCTAssertNil(ShareRules.nearest([first], to: at.addingTimeInterval(8000)))
        let tie = ShareCandidate(leadID: UUID(), name: "Dev Example", callID: UUID(), time: at.addingTimeInterval(60))
        XCTAssertNil(ShareRules.nearest([first, tie], to: at))
    }
    func testStableIDsAreScoped() {
        XCTAssertEqual(ShareRules.id("workspace:call:hash"), ShareRules.id("workspace:call:hash"))
        XCTAssertNotEqual(ShareRules.id("workspace:call:hash"), ShareRules.id("other:call:hash"))
        XCTAssertNotNil(UUID(uuidString: ShareRules.id("workspace:call:hash")))
    }
}

final class ShareProtocol: URLProtocol {
    static var handler: ((URLRequest) throws -> (Int, [String: Any]))?
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        do {
            let (status, body) = try Self.handler!(request)
            let response = HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!
            client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: try JSONSerialization.data(withJSONObject: body))
            client?.urlProtocolDidFinishLoading(self)
        } catch { client?.urlProtocol(self, didFailWithError: error) }
    }
    override func stopLoading() {}
}

final class ShareUploadTests: XCTestCase {
    func testSimulatorUploadReconcilesAndAttachesSameCallOnReplay() async throws {
        let config = URLSessionConfiguration.ephemeral; config.protocolClasses = [ShareProtocol.self]
        let api = ShareAPI(cookies: [], configuration: config)
        defer { api.close(); ShareProtocol.handler = nil }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".wav")
        try Data(repeating: 0, count: 44).write(to: file); defer { try? FileManager.default.removeItem(at: file) }
        let hash = try ShareRules.hash(file), tenant = UUID().uuidString, person = UUID().uuidString
        let policy = String(repeating: "a", count: 64)
        var puts = 0, attaches: [[String: Any]] = [], sourcePath: String?
        let candidate = ShareCandidate(leadID: UUID(), name: "Asha Example", callID: UUID(), time: Date())
        ShareProtocol.handler = { request in
            let path = request.url!.path
            XCTAssertEqual(request.url!.host, "salesxray.authorityclosers.com")
            if path.hasSuffix("phone-book") { return (200, ["organisation_workspace": true, "tenant_id": tenant, "person_id": person]) }
            XCTAssertEqual(request.value(forHTTPHeaderField: "X-Auto-Capture-Identity"), tenant + ":" + person)
            if path.hasSuffix("auto-analysis") { return (200, ["state": "on", "can_start": true, "terms_sha256": policy]) }
            if path.hasSuffix("upload-policy") { return (200, ["policy_sha256": policy]) }
            if path.hasSuffix("/source") {
                puts += 1; sourcePath = String(path.dropLast(7))
                XCTAssertEqual(request.value(forHTTPHeaderField: "X-Capture-Source"), "ios_share")
                XCTAssertEqual(request.value(forHTTPHeaderField: "X-Upload-Consent"), "standing")
                XCTAssertEqual(request.value(forHTTPHeaderField: "X-Source-Sha256"), hash)
                return (202, ["source_sha256": hash, "automatic_progression": true])
            }
            if path.hasSuffix("/recordings") {
                let body: Data
                if let data = request.httpBody { body = data }
                else {
                    let stream = try XCTUnwrap(request.httpBodyStream); stream.open(); defer { stream.close() }
                    var data = Data(), bytes = [UInt8](repeating: 0, count: 1024)
                    while stream.hasBytesAvailable { let count = stream.read(&bytes, maxLength: bytes.count); if count <= 0 { break }; data.append(contentsOf: bytes.prefix(count)) }
                    body = data
                }
                attaches.append(try JSONSerialization.jsonObject(with: body) as! [String: Any])
                return (200, [:])
            }
            return path == sourcePath ? (200, ["source_sha256": hash]) : (404, [:])
        }
        try await api.bind()
        try await api.upload(file, candidate: candidate)
        try await api.upload(file, candidate: candidate)
        XCTAssertEqual(puts, 1)
        XCTAssertEqual(attaches.count, 2)
        XCTAssertEqual(attaches[0]["command_id"] as? String, attaches[1]["command_id"] as? String)
        XCTAssertEqual(attaches[0]["call_event_id"] as? String, candidate.callID!.uuidString)
    }
    func testConsentOffSendsNoAudio() async throws {
        let config = URLSessionConfiguration.ephemeral; config.protocolClasses = [ShareProtocol.self]
        let api = ShareAPI(cookies: [], configuration: config)
        defer { api.close(); ShareProtocol.handler = nil }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".caf")
        try Data([1, 2]).write(to: file); defer { try? FileManager.default.removeItem(at: file) }
        ShareProtocol.handler = { request in
            XCTAssertEqual(request.httpMethod, "GET")
            if request.url!.path.hasSuffix("phone-book") { return (200, ["organisation_workspace": true, "tenant_id": UUID().uuidString, "person_id": UUID().uuidString]) }
            return (200, ["state": "off"])
        }
        try await api.bind()
        do {
            try await api.upload(file, candidate: ShareCandidate(leadID: UUID(), name: "Asha Example", callID: nil, time: nil))
            XCTFail("Consent off must block upload")
        } catch { XCTAssertTrue(error is ShareError) }
    }
}
