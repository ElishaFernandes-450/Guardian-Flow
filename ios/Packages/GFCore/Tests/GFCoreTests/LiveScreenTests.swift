import XCTest
@testable import GFCore

final class LiveScreenTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport, userId: String? = "u1") -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        store.userId = userId
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testRequestLiveInsertsAPendingCommandAndReturnsItsId() async {
        let transport = ScriptedTransport([(201, #"[{"id":"cmd1"}]"#)])
        let family = authedFamily(transport)

        let result = await family.requestLive(familyId: "fam1", childId: "c1", deviceId: "d1")

        guard case .ok(let id) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(id, "cmd1")
        let calls = await transport.calls
        let body = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["command"] as? String, "live_view")
        XCTAssertEqual(body?["status"] as? String, "pending")
        XCTAssertEqual(body?["created_by"] as? String, "u1")
    }

    func testStopLiveSendsTheStopCommand() async {
        let transport = ScriptedTransport([(201, #"[{"id":"cmd2"}]"#)])
        let family = authedFamily(transport)

        let result = await family.stopLive(familyId: "fam1", childId: "c1", deviceId: "d1")

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        let calls = await transport.calls
        let body = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["command"] as? String, "live_view_stop")
    }

    func testRequestLiveFailsWithoutASignedInUser() async {
        let transport = ScriptedTransport([(status: Int, body: String)]())
        let family = authedFamily(transport, userId: nil)

        let result = await family.requestLive(familyId: "fam1", childId: "c1", deviceId: "d1")

        guard case .err(let code, _, _) = result else { return XCTFail("expected failure, got \(result)") }
        XCTAssertEqual(code, "session_ended")
        let calls = await transport.calls
        XCTAssertTrue(calls.isEmpty, "should not make a network call without a signed-in user")
    }

    func testCommandStatusReadsTheStatusColumn() async {
        let transport = ScriptedTransport([(200, #"[{"status":"delivered"}]"#)])
        let family = authedFamily(transport)

        let result = await family.commandStatus(id: "cmd1")

        guard case .ok(let status) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(status, "delivered")
    }

    func testCommandStatusIsNilWhenRowIsGone() async {
        let transport = ScriptedTransport([(200, "[]")])
        let family = authedFamily(transport)

        let result = await family.commandStatus(id: "cmd1")

        guard case .ok(let status) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertNil(status)
    }

    func testLiveFrameDownloadsFromTheLiveViewBucketWithACacheBuster() async {
        let transport = ScriptedTransport([(200, Data([0xFF, 0xD8, 0xFF]))])
        let family = authedFamily(transport)

        let result = await family.liveFrame(familyId: "fam1", childId: "c1")

        guard case .ok(let data) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(data, Data([0xFF, 0xD8, 0xFF]))
        let calls = await transport.calls
        let url = calls[0].request.url?.absoluteString ?? ""
        XCTAssertTrue(url.contains("/storage/v1/object/authenticated/live-view/fam1/c1/frame.jpg"), url)
        XCTAssertTrue(url.contains("?t="), "should bust the cache so a stale frame is never returned")
    }
}
