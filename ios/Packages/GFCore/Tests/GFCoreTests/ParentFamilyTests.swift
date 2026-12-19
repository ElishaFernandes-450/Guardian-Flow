import XCTest
@testable import GFCore

final class ParentFamilyTests: XCTestCase {
    private func authedClient(_ transport: ScriptedTransport) -> SupabaseClient {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return SupabaseClient(cfg: testConfig, store: store, transport: transport)
    }

    func testMeParsesContext() async {
        let transport = ScriptedTransport([(200, #"{"email":"a@example.com","email_verified":true,"family_id":"f1","family_name":"The Smiths","role":"admin"}"#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.me()

        guard case .ok(let me) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(me, Me(email: "a@example.com", verified: true, familyId: "f1", familyName: "The Smiths", role: "admin"))
    }

    func testCreateFamilyAlsoSetsTheFamilysTimezone() async {
        let transport = ScriptedTransport([
            (200, #""fam1""#),  // create_my_family returns a bare JSON string
            (204, ""),          // the follow-up timezone update
        ])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.createFamily(name: "The Smiths")

        guard case .ok(let id) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(id, "fam1")
        let calls = await transport.calls
        XCTAssertEqual(calls.count, 2)
        XCTAssertTrue(calls[1].request.url?.absoluteString.contains("families?id=eq.fam1") == true)
    }

    func testChildrenParsesRows() async {
        let transport = ScriptedTransport([(200, #"[{"id":"c1","name":"Alex","daily_limit_minutes":90,"location_sharing_enabled":true},{"id":"c2","name":"Sam","daily_limit_minutes":null,"location_sharing_enabled":false}]"#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.children()

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows, [
            ChildRow(id: "c1", name: "Alex", dailyLimitMinutes: 90, locationSharing: true),
            ChildRow(id: "c2", name: "Sam", dailyLimitMinutes: nil, locationSharing: false),
        ])
    }

    func testAddChildReturnsTheNewRow() async {
        let transport = ScriptedTransport([(201, #"[{"id":"c3","name":"Jo"}]"#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.addChild(familyId: "f1", name: "Jo")

        guard case .ok(let row) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(row.id, "c3")
        XCTAssertEqual(row.name, "Jo")
    }

    func testDevicesFiltersOutExpiredPendingRows() async {
        let transport = ScriptedTransport([(200, #"""
        [
          {"id":"d1","child_id":"c1","name":"Alex's phone","status":"active","approved_at":"2026-12-01T00:00:00Z","pending_expires_at":null},
          {"id":"d2","child_id":"c1","name":"Old request","status":"pending","approved_at":null,"pending_expires_at":"2000-01-01T00:00:00Z"},
          {"id":"d3","child_id":"c2","name":"Sam's phone","status":"pending","approved_at":null,"pending_expires_at":"2099-01-01T00:00:00Z"}
        ]
        """#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.devices()

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.map(\.id), ["d1", "d3"], "the expired pending row (d2) should be dropped")
        XCTAssertTrue(rows[0].isActive)
        XCTAssertTrue(rows[1].isPending)
    }

    func testCreateCodeAcceptsABareObjectResponse() async {
        let transport = ScriptedTransport([(200, #"{"pairing_code":"23456789AB","code_expires_at":"2026-12-19T12:00:00Z"}"#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.createCode(childId: "c1")

        guard case .ok(let newCode) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(newCode.code, "23456789AB")
    }

    func testCreateCodeAcceptsAOneRowArrayResponse() async {
        let transport = ScriptedTransport([(200, #"[{"pairing_code":"23456789AB","code_expires_at":"2026-12-19T12:00:00Z"}]"#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.createCode(childId: "c1")

        guard case .ok(let newCode) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(newCode.code, "23456789AB")
    }

    func testApproveReportsWrongPinWithAttemptsLeft() async {
        let transport = ScriptedTransport([(200, #"{"ok":false,"error":"wrong_pin","attempts_left":2}"#)])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.approve(deviceId: "d1", pin: "000000")

        guard case .ok(let approval) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertFalse(approval.ok)
        XCTAssertEqual(approval.error, "wrong_pin")
        XCTAssertEqual(approval.attemptsLeft, 2)
    }

    func testRevokeSucceeds() async {
        let transport = ScriptedTransport([(200, "{}")])
        let family = ParentFamily(client: authedClient(transport))

        let result = await family.revoke(deviceId: "d1")

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
    }
}
