import XCTest
@testable import GFCore

final class PairingRulesTests: XCTestCase {
    func testNormalizeFixesLookAlikes() {
        XCTAssertEqual(PairingRules.normalizeCode("o1l-i0o9"), "0111009")
    }

    func testNormalizeUppercasesAndStripsPunctuation() {
        XCTAssertEqual(PairingRules.normalizeCode("ab12 cd-34"), "AB12CD34")
    }

    func testValidCodeAcceptsTenAlphabetSymbols() {
        XCTAssertTrue(PairingRules.isValidCode("23456789AB"))
    }

    func testValidCodeRejectsWrongLength() {
        XCTAssertFalse(PairingRules.isValidCode("2345"))
    }

    func testValidCodeAcceptsLookAlikeTypedForm() {
        // "O" -> "0", "I"/"L" -> "1", so this should normalize to a valid 10-symbol code.
        XCTAssertTrue(PairingRules.isValidCode("OI23456789"))
    }

    func testPrettyCodeAddsDashInMiddle() {
        XCTAssertEqual(PairingRules.prettyCode("23456789AB"), "23456-789AB")
    }

    func testCodeFromScanParsesJoinUri() {
        let uri = PairingRules.joinUri("23456789ab")
        XCTAssertEqual(PairingRules.codeFromScan(uri), "23456789AB")
    }

    func testCodeFromScanRejectsUnrelatedText() {
        XCTAssertNil(PairingRules.codeFromScan("https://example.com"))
        XCTAssertNil(PairingRules.codeFromScan(nil))
    }

    func testValidPinRequiresSixDigits() {
        XCTAssertTrue(PairingRules.isValidPin("123456"))
        XCTAssertFalse(PairingRules.isValidPin("12345"))
        XCTAssertFalse(PairingRules.isValidPin("12345a"))
    }

    func testFormatCountdownNeverNegative() {
        XCTAssertEqual(PairingRules.formatCountdown(-5), "0:00")
        XCTAssertEqual(PairingRules.formatCountdown(599), "9:59")
    }

    func testPinGuardLocksAfterFiveWrongTries() {
        let guardObj = PinGuard(correctPin: "123456")
        for _ in 0..<4 {
            XCTAssertEqual(guardObj.submit("000000"), .wrong)
        }
        XCTAssertEqual(guardObj.submit("000000"), .locked)
        XCTAssertTrue(guardObj.locked)
        // Locked stays locked even with the right PIN afterwards.
        XCTAssertEqual(guardObj.submit("123456"), .locked)
    }

    func testPinGuardApprovesCorrectPinBeforeLockout() {
        let guardObj = PinGuard(correctPin: "123456")
        XCTAssertEqual(guardObj.submit("000000"), .wrong)
        XCTAssertEqual(guardObj.submit("123456"), .approved)
        XCTAssertFalse(guardObj.locked)
    }

    func testPinGuardRejectsBadFormatWithoutCountingAsATry() {
        let guardObj = PinGuard(correctPin: "123456")
        XCTAssertEqual(guardObj.submit("12"), .invalidFormat)
        XCTAssertEqual(guardObj.wrongTries, 0)
    }
}

final class ErrorTextTests: XCTestCase {
    func testKnownCodeMapsToPlainSentence() {
        XCTAssertEqual(
            ErrorText.friendly(code: "invalid_credentials", rawMessage: nil, httpStatus: 0),
            "That email or password is not right."
        )
    }

    func testServerErrorRangeMapsToRetryMessage() {
        XCTAssertEqual(
            ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 503),
            "The server had a problem. Please try again in a moment."
        )
    }

    func testUnknownFallsBackToGenericMessage() {
        XCTAssertEqual(
            ErrorText.friendly(code: "something_new", rawMessage: nil, httpStatus: 0),
            "Something went wrong. Please try again."
        )
    }
}

final class SupabaseConfigTests: XCTestCase {
    func testPlaceholderValuesAreNotConfigured() {
        let cfg = SupabaseConfig(url: "https://YOUR-PROJECT.supabase.co", anonKey: "YOUR-ANON-KEY")
        XCTAssertFalse(cfg.isConfigured)
    }

    func testRealLookingValuesAreConfigured() {
        let cfg = SupabaseConfig(url: "https://cpscqdbmwfespcydihwa.supabase.co", anonKey: String(repeating: "a", count: 40))
        XCTAssertTrue(cfg.isConfigured)
    }

    func testTrailingSlashIsTrimmedFromBaseUrl() {
        let cfg = SupabaseConfig(url: "https://example.supabase.co/", anonKey: "x")
        XCTAssertEqual(cfg.baseUrl, "https://example.supabase.co")
    }
}
