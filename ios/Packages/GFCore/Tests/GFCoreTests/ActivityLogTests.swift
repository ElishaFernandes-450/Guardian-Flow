import XCTest
@testable import GFCore

final class ActivityLogTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testFamilyTimezoneReadsTheSavedValue() async {
        let transport = ScriptedTransport([(200, #"[{"timezone":"Asia/Kolkata"}]"#)])
        let family = authedFamily(transport)

        let result = await family.familyTimezone(familyId: "fam1")

        guard case .ok(let tz) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(tz, "Asia/Kolkata")
    }

    func testFamilyTimezoneIsNilWhenNotSetYet() async {
        let transport = ScriptedTransport([(200, #"[{"timezone":null}]"#)])
        let family = authedFamily(transport)

        let result = await family.familyTimezone(familyId: "fam1")

        guard case .ok(let tz) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertNil(tz)
    }

    func testActivityLogParsesRowsAndQueriesTheRightDayWindow() async {
        let transport = ScriptedTransport([(200, #"""
        [{"package_id":"com.example.games","app_name":"Fun Games","title":"Level 5","started_at":"2026-12-19T10:00:00Z","ended_at":"2026-12-19T10:05:00Z"}]
        """#)])
        let family = authedFamily(transport)
        let utc = TimeZone(identifier: "UTC")!
        let day = ISO8601DateFormatter().date(from: "2026-12-19T12:00:00Z")!

        let result = await family.activityLog(childId: "c1", day: day, zone: utc)

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(rows[0].packageId, "com.example.games")
        XCTAssertEqual(rows[0].appName, "Fun Games")
        XCTAssertEqual(rows[0].title, "Level 5")

        let calls = await transport.calls
        let url = calls[0].request.url?.absoluteString ?? ""
        XCTAssertTrue(url.contains("started_at=gte.2026-12-19T00:00:00Z"), url)
        XCTAssertTrue(url.contains("started_at=lt.2026-12-20T00:00:00Z"), url)
    }

    func testActivityLogFallsBackToPackageIdWhenAppNameIsBlank() async {
        let transport = ScriptedTransport([(200, #"""
        [{"package_id":"com.example.games","app_name":"","title":"","started_at":"2026-12-19T10:00:00Z","ended_at":"2026-12-19T10:05:00Z"}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.activityLog(childId: "c1", day: Date(), zone: TimeZone(identifier: "UTC")!)

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(rows.first?.appName, "com.example.games")
    }

    func testActivityLogSkipsRowsMissingTimestamps() async {
        let transport = ScriptedTransport([(200, #"""
        [{"package_id":"com.example.games","app_name":"Fun Games","title":"","started_at":null,"ended_at":null}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.activityLog(childId: "c1", day: Date(), zone: TimeZone(identifier: "UTC")!)

        guard case .ok(let rows) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertTrue(rows.isEmpty)
    }
}
