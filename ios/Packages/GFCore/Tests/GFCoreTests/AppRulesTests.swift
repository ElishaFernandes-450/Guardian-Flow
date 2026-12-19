import XCTest
@testable import GFCore

final class AppRulesTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testInstalledAppsParsesAndDedupes() async {
        let transport = ScriptedTransport([(200, #"""
        [{"package_id":"com.example.games","name":"Fun Games","first_seen_at":"2026-12-01T00:00:00Z"},
         {"package_id":"com.example.games","name":"Fun Games","first_seen_at":"2026-12-01T00:00:00Z"},
         {"package_id":"com.example.blank","name":"","first_seen_at":null}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.installedApps(childId: "c1")

        guard case .ok(let apps) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(apps.count, 2)
        XCTAssertEqual(apps[0].name, "Fun Games")
        XCTAssertNotNil(apps[0].firstSeen)
        XCTAssertEqual(apps[1].name, "com.example.blank") // blank name falls back to the package id
        XCTAssertNil(apps[1].firstSeen)
    }

    func testAppRulesParsesSavedRules() async {
        let transport = ScriptedTransport([(200, #"""
        [{"package_id":"com.example.games","rule":"limit","daily_limit_minutes":30},
         {"package_id":"com.example.social","rule":"block","daily_limit_minutes":null}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.appRules(childId: "c1")

        guard case .ok(let rules) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rules.count, 2)
        XCTAssertEqual(rules[0].rule, "limit")
        XCTAssertEqual(rules[0].minutes, 30)
        XCTAssertEqual(rules[1].rule, "block")
        XCTAssertNil(rules[1].minutes)
    }

    func testSetAppRuleDeletesThenInsertsWithLimit() async {
        let transport = ScriptedTransport([(204, ""), (201, #"[{"id":"r1"}]"#)])
        let family = authedFamily(transport)
        let app = InstApp(packageId: "com.example.games", name: "Fun Games", firstSeen: nil)

        let result = await family.setAppRule(familyId: "fam1", childId: "c1", app: app, rule: "limit", minutes: 45)

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        let calls = await transport.calls
        XCTAssertEqual(calls.count, 2)
        XCTAssertEqual(calls[0].request.httpMethod, "DELETE")
        XCTAssertEqual(calls[1].request.httpMethod, "POST")
        let body = try? JSONSerialization.jsonObject(with: calls[1].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["rule"] as? String, "limit")
        XCTAssertEqual(body?["daily_limit_minutes"] as? Int, 45)
        XCTAssertEqual(body?["package_id"] as? String, "com.example.games")
    }

    func testSetAppRuleWithNilRuleOnlyDeletes() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)
        let app = InstApp(packageId: "com.example.games", name: "Fun Games", firstSeen: nil)

        let result = await family.setAppRule(familyId: "fam1", childId: "c1", app: app, rule: nil, minutes: nil)

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        let calls = await transport.calls
        XCTAssertEqual(calls.count, 1)
        XCTAssertEqual(calls[0].request.httpMethod, "DELETE")
    }

    func testSetAppRuleStopsIfDeleteFails() async {
        let transport = ScriptedTransport([(500, #"{"message":"server error"}"#)])
        let family = authedFamily(transport)
        let app = InstApp(packageId: "com.example.games", name: "Fun Games", firstSeen: nil)

        let result = await family.setAppRule(familyId: "fam1", childId: "c1", app: app, rule: "block", minutes: nil)

        guard case .err = result else { return XCTFail("expected failure, got \(result)") }
        let calls = await transport.calls
        XCTAssertEqual(calls.count, 1, "should not try to insert after a failed delete")
    }
}
