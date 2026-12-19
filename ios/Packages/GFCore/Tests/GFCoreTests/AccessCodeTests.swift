import XCTest
@testable import GFCore

final class AccessCodeTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testCreateAccessCodeParsesFromBareObject() async {
        let transport = ScriptedTransport([(200, #"{"code":"123456","expires_at":"2026-12-19T12:00:00Z","minutes":15}"#)])
        let family = authedFamily(transport)

        let result = await family.createAccessCode(childId: "c1", minutes: 15)

        guard case .ok(let access) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(access.code, "123456")
        XCTAssertEqual(access.minutes, 15)
        let calls = await transport.calls
        let body = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(body?["p_minutes"] as? Int, 15)
    }

    func testCreateAccessCodeParsesFromOneRowArray() async {
        let transport = ScriptedTransport([(200, #"[{"code":"654321","expires_at":"2026-12-19T12:00:00Z"}]"#)])
        let family = authedFamily(transport)

        let result = await family.createAccessCode(childId: "c1", minutes: 10)

        guard case .ok(let access) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(access.code, "654321")
        XCTAssertEqual(access.minutes, 10, "falls back to the requested minutes when the row doesn't echo it back")
    }
}
