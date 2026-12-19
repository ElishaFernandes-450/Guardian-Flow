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
        XCTAssertEqual(first?["daily_limit_minutes"] as? Int, 90)
        XCTAssertTrue((second?["daily_limit_minutes"]) is NSNull)
    }

    func testSetLocationSharingSendsBoolean() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setLocationSharing(childId: "c1", on: true)

        let calls = await transport.calls
        let json = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(json?["location_sharing_enabled"] as? Bool, true)
    }

    func testRenameDeviceTrimsWhitespace() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.renameDevice(deviceId: "d1", name: "  Alex's iPhone  ")

        let calls = await transport.calls
        let json = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        XCTAssertEqual(json?["name"] as? String, "Alex's iPhone")
    }

    func testControlsParsesTheFullRow() async {
        let transport = ScriptedTransport([(200, #"""
        [{"locked_at":null,"lock_mode":"always","bonus_until":null,"daily_limit_enabled":true,
          "weekly_limits":{"mon":60,"tue":60,"wed":60,"thu":60,"fri":90,"sat":180,"sun":180},
          "today_limit_minutes":45,"today_limit_date":"2026-12-19",
          "downtime_enabled":true,"downtime_start":"21:00:00","downtime_end":"07:00:00",
          "school_enabled":true,"school_start":"08:00:00","school_end":"15:00:00",
          "web_filter":"moderate","safesearch":"strict",
          "emergency_contacts":[{"name":"Mom","number":"555-1234"},{"name":"","number":""}]}]
        """#)])
        let family = authedFamily(transport)

        let result = await family.controls(childId: "c1")

        guard case .ok(let controls) = result, let controls else { return XCTFail("expected a row, got \(result)") }
        XCTAssertEqual(controls.lockMode, "always")
        XCTAssertTrue(controls.dailyEnabled)
        XCTAssertEqual(controls.weekly, [60, 60, 60, 60, 90, 180, 180])
        XCTAssertEqual(controls.todayMinutes, 45)
        XCTAssertTrue(controls.downtimeEnabled)
        XCTAssertEqual(controls.downtimeStart, "21:00")
        XCTAssertEqual(controls.downtimeEnd, "07:00")
        XCTAssertTrue(controls.schoolEnabled)
        XCTAssertEqual(controls.webFilter, "moderate")
        XCTAssertEqual(controls.safesearch, "strict")
        XCTAssertEqual(controls.emergency, [EmergencyContact(name: "Mom", number: "555-1234")], "a contact with no number should be dropped")
    }

    func testControlsUsesDefaultsWhenFieldsAreMissing() async {
        let transport = ScriptedTransport([(200, "[{}]")])
        let family = authedFamily(transport)

        let result = await family.controls(childId: "c1")

        guard case .ok(let controls) = result, let controls else { return XCTFail("expected a row, got \(result)") }
        XCTAssertEqual(controls.lockMode, "emergency_only")
        XCTAssertEqual(controls.weekly, Array(repeating: 120, count: 7))
        XCTAssertEqual(controls.downtimeStart, "21:00")
        XCTAssertEqual(controls.webFilter, "explicit")
        XCTAssertTrue(controls.emergency.isEmpty)
    }

    func testTodayLimitPrefersOneDayOverrideOverWeeklySchedule() {
        let utc = TimeZone(identifier: "UTC")!
        let monday = ISO8601DateFormatter().date(from: "2026-12-14T12:00:00Z")! // a Monday
        let withOverride = ChildControls(lockedAt: nil, bonusUntil: nil, weekly: [60, 70, 80, 90, 100, 110, 120],
                                          todayMinutes: 45, todayDate: "2026-12-14")
        XCTAssertEqual(withOverride.todayLimit(zone: utc, now: monday), 45)

        let withoutOverride = ChildControls(lockedAt: nil, bonusUntil: nil, weekly: [60, 70, 80, 90, 100, 110, 120])
        XCTAssertEqual(withoutOverride.todayLimit(zone: utc, now: monday), 60, "Monday is the first entry in the weekly schedule")
    }

    func testSetWeeklyLimitsSendsAllSevenDays() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setWeeklyLimits(childId: "c1", weekly: [10, 20, 30, 40, 50, 60, 70], enabled: true)

        let calls = await transport.calls
        let json = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        let weekly = json?["weekly_limits"] as? [String: Any]
        XCTAssertEqual(weekly?["mon"] as? Int, 10)
        XCTAssertEqual(weekly?["sun"] as? Int, 70)
        XCTAssertEqual(json?["daily_limit_enabled"] as? Bool, true)
    }

    func testSetEmergencyContactsSendsNameAndNumberPairs() async {
        let transport = ScriptedTransport([(204, "")])
        let family = authedFamily(transport)

        _ = await family.setEmergencyContacts(childId: "c1", contacts: [EmergencyContact(name: "Mom", number: "555-1234")])

        let calls = await transport.calls
        let json = try? JSONSerialization.jsonObject(with: calls[0].request.httpBody!) as? [String: Any]
        let contacts = json?["emergency_contacts"] as? [[String: Any]]
        XCTAssertEqual(contacts?.first?["name"] as? String, "Mom")
        XCTAssertEqual(contacts?.first?["number"] as? String, "555-1234")
    }
}
