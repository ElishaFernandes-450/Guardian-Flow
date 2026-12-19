import XCTest
@testable import GFCore

final class PhoneUnlockRecoveryTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testRecoveryStatusWhenEnrolled() async {
        let transport = ScriptedTransport([(200, #"{"enrolled":true,"created_at":"2026-12-01T00:00:00Z"}"#)])
        let family = authedFamily(transport)

        let result = await family.recoveryStatus(familyId: "fam1")

        guard case .ok(let status) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertTrue(status.enrolled)
        XCTAssertEqual(status.createdAt, "2026-12-01T00:00:00Z")
    }

    func testRecoveryStatusWhenNotEnrolled() async {
        let transport = ScriptedTransport([(200, #"{"enrolled":false,"created_at":null}"#)])
        let family = authedFamily(transport)

        let result = await family.recoveryStatus(familyId: "fam1")

        guard case .ok(let status) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertFalse(status.enrolled)
        XCTAssertNil(status.createdAt)
    }

    func testRecoveryEnrollParsesTheSecretAndUrl() async {
        let transport = ScriptedTransport([(200, #"{"secret":"ABC123","otpauth_url":"otpauth://totp/GuardianFlow","period_sec":900}"#)])
        let family = authedFamily(transport)

        let result = await family.recoveryEnroll(familyId: "fam1")

        guard case .ok(let enrollment) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(enrollment.secret, "ABC123")
        XCTAssertEqual(enrollment.periodSeconds, 900)
    }

    func testRecoveryConfirmReportsOkOrNot() async {
        let ok = ScriptedTransport([(200, #"{"ok":true}"#)])
        let okFamily = authedFamily(ok)
        let result1 = await okFamily.recoveryConfirm(familyId: "fam1", code: "123456")
        guard case .ok(let confirmed) = result1 else { return XCTFail("expected success, got \(result1)") }
        XCTAssertTrue(confirmed)

        let bad = ScriptedTransport([(200, #"{"ok":false}"#)])
        let badFamily = authedFamily(bad)
        let result2 = await badFamily.recoveryConfirm(familyId: "fam1", code: "000000")
        guard case .ok(let confirmed2) = result2 else { return XCTFail("expected success, got \(result2)") }
        XCTAssertFalse(confirmed2)
    }
}
