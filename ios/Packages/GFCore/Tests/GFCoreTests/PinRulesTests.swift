import XCTest
@testable import GFCore

final class PinRulesTests: XCTestCase {
    func testValidPinsAreFourToEightDigits() {
        XCTAssertTrue(PinRules.isValid("4829"))
        XCTAssertTrue(PinRules.isValid("48291037"))
        XCTAssertFalse(PinRules.isValid("123"))
        XCTAssertFalse(PinRules.isValid("123456789"))
        XCTAssertFalse(PinRules.isValid("12a4"))
        XCTAssertFalse(PinRules.isValid(""))
    }

    func testWeakPinsAreRejected() {
        for p in ["0000", "1111", "1234", "4321", "56789", "9876"] { XCTAssertTrue(PinRules.isWeak(p), p) }
        for p in ["4829", "1357", "2580", "1212"] { XCTAssertFalse(PinRules.isWeak(p), p) }
    }

    func testLockoutGrowsAndStopsAtFifteenMinutes() {
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 0), 0)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 4), 0)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 5), 30)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 6), 60)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 7), 120)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 8), 240)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 9), 480)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 10), 900)
        XCTAssertEqual(PinRules.lockoutSeconds(failures: 500), 900)
    }

    func testHashIsRepeatableOnlyWithSameSaltAndPin() {
        let salt = PinRules.newSalt()
        let h = PinRules.hash("4829", salt: salt)
        XCTAssertEqual(h.count, 32)
        XCTAssertEqual(h, PinRules.hash("4829", salt: salt))
        XCTAssertTrue(PinRules.matches("4829", salt: salt, expected: h))
        XCTAssertFalse(PinRules.matches("4830", salt: salt, expected: h))
        XCTAssertFalse(PinRules.matches("4829", salt: PinRules.newSalt(), expected: h))
    }

    func testIdleLockHappensAtExactlyFiveMinutes() {
        XCTAssertFalse(PinRules.idleExpired(idleMs: 299_999, timeoutMinutes: 5))
        XCTAssertTrue(PinRules.idleExpired(idleMs: 300_000, timeoutMinutes: 5))
        XCTAssertTrue(PinRules.idleExpired(idleMs: 10 * 60_000, timeoutMinutes: 5))
        XCTAssertFalse(PinRules.idleExpired(idleMs: 60_000, timeoutMinutes: 2))
        XCTAssertTrue(PinRules.idleExpired(idleMs: 120_000, timeoutMinutes: 2))
    }
}
