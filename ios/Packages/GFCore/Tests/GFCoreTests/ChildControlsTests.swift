import XCTest
@testable import GFCore

final class ChildControlsTests: XCTestCase {
    private func authedFamily(_ transport: ScriptedTransport) -> ParentFamily {
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        store.refreshToken = "ref"
        return ParentFamily(client: SupabaseClient(cfg: testConfig, store: store, transport: transport))
    }

    func testControlsReadsLockedAndBonusState() async {
        let transport = ScriptedTransport([(200, #"[{"locked_at":"2026-12-19T10:00:00Z","bonus_until":null}]"#)])
        let family = authedFamily(transport)

        let result = await family.controls(childId: "c1")

        guard case .ok(let controls) = result, let controls else { return XCTFail("expected a row, got \(result)") }
        XCTAssertTrue(controls.isLocked)
        XCTAssertFalse(controls.isBonusActive())
    }

    func testControlsReturnsNilWhenNoRowExistsYet() async {
        let transport = ScriptedTransport([(200, "[]")])
        let family = authedFamily(transport)

        let result = await family.controls(childId: "c1")

        guard case .ok(let controls) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertNil(controls)
    }

    func testIsBonusActiveComparesAgainstAGivenTime() {
        let controls = ChildControls(lockedAt: nil, bonusUntil: Date().addingTimeInterval(600))
        XCTAssertTrue(controls.isBonusActive(now: Date()))
        XCTAssertFalse(controls.isBonusActive(now: Date().addingTimeInterval(700)))
    }

    func testSetLockedOnSendsAnIsoTimestamp() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        let result = await family.setLocked(childId: "c1", on: true)

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        let calls = await transport.calls
        guard let body = calls.first?.request.httpBody, let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            return XCTFail("expected a JSON body")
        }
        XCTAssertNotNil(json["locked_at"] as? String)
    }

    func testSetLockedOffSendsNull() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setLocked(childId: "c1", on: false)

        let calls = await transport.calls
        guard let body = calls.first?.request.httpBody, let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            return XCTFail("expected a JSON body")
        }
        XCTAssertTrue(json["locked_at"] is NSNull)
    }

    func testSetBonusAlsoClearsAnyManualLock() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setBonus(childId: "c1", minutes: 30)

        let calls = await transport.calls
        guard let body = calls.first?.request.httpBody, let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            return XCTFail("expected a JSON body")
        }
        XCTAssertNotNil(json["bonus_until"] as? String)
        XCTAssertTrue(json["locked_at"] is NSNull, "giving bonus time should also unlock the phone")
    }

    func testSetBonusNilCancelsBonusTimeWithoutTouchingLock() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setBonus(childId: "c1", minutes: nil)

        let calls = await transport.calls
        guard let body = calls.first?.request.httpBody, let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            return XCTFail("expected a JSON body")
        }
        XCTAssertTrue(json["bonus_until"] is NSNull)
        XCTAssertNil(json["locked_at"], "cancelling bonus time alone shouldn't touch the lock")
    }

    func testSetDailyLimitSendsMinutesOrNull() async {
        let transport = ScriptedTransport([(204, ""), (204, "")])
        let family = authedFamily(transport)

        _ = await family.setDailyLimit(childId: "c1", minutes: 90)
        _ = await family.setDailyLimit(childId: "c1", minutes: nil)

        let calls = await transport.calls
        let first = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        let second = try? JSONSerialization.jsonObject(with: calls[1].request.httpBody!) as? [String: Any]
        XCTAssertEqual(first??["daily_limit_minutes"] as? Int, 90)
        XCTAssertTrue((second??["daily_limit_minutes"]) is NSNull)
    }

    func testSetLocationSharingSendsBoolean() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setLocationSharing(childId: "c1", on: true)

        let calls = await transport.calls
        let json = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(json??["location_sharing_enabled"] as? Bool, true)
    }

    func testRenameDeviceTrimsWhitespace() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.renameDevice(deviceId: "d1", name: "  Alex's iPhone  ")

        let calls = await transport.calls
        let json = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(json??["name"] as? String, "Alex's iPhone")
    }
}
