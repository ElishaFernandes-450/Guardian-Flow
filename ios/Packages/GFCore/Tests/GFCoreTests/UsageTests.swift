import XCTest
@testable import GFCore

final class UsageTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    private let utc = TimeZone(identifier: "UTC")!

    func testUsageForDayParsesAppsLongestFirst() async {
        let transport = ScriptedTransport([(200, #"""
        [{"app_name":"Games","seconds":600,"package_id":"com.example.games"},{"app_name":"Reading","seconds":120,"package_id":null}]
        """#)])
        let family = authedFamily(transport)
        let day = ISO8601DateFormatter().date(from: "2026-12-19T12:00:00Z")!

        let result = await family.usageForDay(childId: "c1", day: day, zone: utc)

        guard case .ok(let apps) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(apps.count, 2)
        XCTAssertEqual(apps[0].name, "Games")
        XCTAssertEqual(apps[0].seconds, 600)
        XCTAssertEqual(apps[0].packageId, "com.example.games")
        XCTAssertNil(apps[1].packageId)

        let calls = await transport.calls
        let url = calls[0].request.url?.absoluteString ?? ""
        XCTAssertTrue(url.contains("usage_date=eq.2026-12-19"), url)
    }

    func testUsageWeekSumsAndFillsZeroDays() async {
        let transport = ScriptedTransport([(200, #"""
        [{"usage_date":"2026-12-17","seconds":100},{"usage_date":"2026-12-17","seconds":50},{"usage_date":"2026-12-19","seconds":200}]
        """#)])
        let family = authedFamily(transport)
        let today = ISO8601DateFormatter().date(from: "2026-12-19T12:00:00Z")!

        let result = await family.usageWeek(childId: "c1", today: today, days: 3, zone: utc)

        guard case .ok(let totals) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(totals.count, 3)
        XCTAssertEqual(totals[0].seconds, 150) // Dec 17: 100 + 50
        XCTAssertEqual(totals[1].seconds, 0)   // Dec 18: no data
        XCTAssertEqual(totals[2].seconds, 200) // Dec 19: 200

        let calls = await transport.calls
        let url = calls[0].request.url?.absoluteString ?? ""
        XCTAssertTrue(url.contains("usage_date=gte.2026-12-17"), url)
    }
}
