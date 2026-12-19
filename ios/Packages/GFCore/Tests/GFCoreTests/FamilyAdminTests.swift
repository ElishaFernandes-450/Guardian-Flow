import XCTest
@testable import GFCore

final class FamilyAdminTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testSessionsParsesDeviceFromUserAgent() async {
        let transport = ScriptedTransport([(200, #"""
        [{"id":"s1","created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-18T00:00:00Z",
          "user_agent":"Mozilla/5.0 (iPhone; CPU iPhone OS 17_0) Safari","ip":"1.2.3.4","is_current":true},
         {"id":"s2","created_at":null,"updated_at":null,"user_agent":"","ip":null,"is_current":false}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.sessions()

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.count, 2)
        XCTAssertEqual(rows[0].device, "iPhone; CPU iPhone OS 17_0")
        XCTAssertTrue(rows[0].isCurrent)
        XCTAssertEqual(rows[1].device, "Unknown device")
    }

    func testRevokeSessionCallsTheRpcWithTheId() async {
        let transport = ScriptedTransport([(200, "null")])
        let family = authedFamily(transport)

        let result = await family.revokeSession(id: "s1")

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        let calls = await transport.calls
        let body = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["p_session_id"] as? String, "s1")
    }

    func testFamilyMembersParsesRows() async {
        let transport = ScriptedTransport([(200, #"""
        [{"user_id":"u1","email":"a@example.com","display_name":"Alex","role":"admin","is_me":true},
         {"user_id":"u2","email":"b@example.com","display_name":null,"role":"parent","is_me":false}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.familyMembers()

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.count, 2)
        XCTAssertEqual(rows[0].name, "Alex")
        XCTAssertTrue(rows[0].isMe)
        XCTAssertNil(rows[1].name)
    }

    func testFamilyInvitesParsesRows() async {
        let transport = ScriptedTransport([(200, #"""
        [{"id":"i1","email":"c@example.com","role":"parent","status":"pending","expires_at":"2026-12-25T00:00:00Z"}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.familyInvites()

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows[0].status, "pending")
        XCTAssertNotNil(rows[0].expires)
    }

    func testCreateInviteParsesTokenFromBareObject() async {
        let transport = ScriptedTransport([(200, #"{"invite_token":"tok123","invite_expires_at":"2026-12-25T00:00:00Z"}"#)])
        let family = authedFamily(transport)

        let result = await family.createInvite(email: " c@example.com ", role: "parent")

        guard case .ok(let invite) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(invite.token, "tok123")
        let calls = await transport.calls
        let body = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["p_email"] as? String, "c@example.com")
    }

    func testCreateInviteParsesTokenFromOneRowArray() async {
        let transport = ScriptedTransport([(200, #"[{"invite_token":"tok456","invite_expires_at":"2026-12-25T00:00:00Z"}]"#)])
        let family = authedFamily(transport)

        let result = await family.createInvite(email: "c@example.com", role: "parent")

        guard case .ok(let invite) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(invite.token, "tok456")
    }

    func testAcceptInviteTrimsTheToken() async {
        let transport = ScriptedTransport([(200, "null")])
        let family = authedFamily(transport)

        _ = await family.acceptInvite(token: "  abc  ")

        let calls = await transport.calls
        let body = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["p_token"] as? String, "abc")
    }

    func testLatestLocationParsesARowOrNil() async {
        let withRow = ScriptedTransport([(200, #"[{"lat":12.5,"lng":77.6,"accuracy_m":15.0,"recorded_at":"2026-12-19T09:00:00Z"}]"#)])
        let familyWithRow = authedFamily(withRow)
        let result1 = await familyWithRow.latestLocation(childId: "c1")
        guard case .ok(let point) = result1, let point else { return XCTFail("expected a point, got \(result1)") }
        XCTAssertEqual(point.lat, 12.5)
        XCTAssertEqual(point.accuracyMeters, 15.0)

        let empty = ScriptedTransport([(200, "[]")])
        let familyEmpty = authedFamily(empty)
        let result2 = await familyEmpty.latestLocation(childId: "c1")
        guard case .ok(let noPoint) = result2 else { return XCTFail("expected success, got \(result2)") }
        XCTAssertNil(noPoint)
    }

    func testNoticesParsesRows() async {
        let transport = ScriptedTransport([(200, #"""
        [{"title":"Heads up","body":"Something happened","created_at":"2026-12-19T09:00:00Z"}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.notices()

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows[0].title, "Heads up")
    }
}
