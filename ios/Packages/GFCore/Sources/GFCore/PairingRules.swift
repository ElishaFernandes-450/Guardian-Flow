import Foundation

/// Pure rules for pairing a child's phone. Mirrors the Android `PairingRules` object and the
/// database (migrations 0006 and 0010) exactly, so a code made or checked on either platform
/// behaves the same way:
/// - Codes are 10 symbols from a 32-symbol alphabet (no I, L, O, U — they look like other symbols).
/// - The database accepts O as 0 and I or L as 1 when a person types a code by hand.
/// - The parent types a 6-digit PIN; 5 wrong tries cancel the request.
public enum PairingRules {
    public static let codeLength = 10
    public static let alphabet = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
    public static let pinLength = 6
    public static let maxPinTries = 5
    public static let codeLifetimeSeconds = 15 * 60
    public static let joinPrefix = "guardianflow://join?code="

    /// Upper-case, drop spaces and dashes, and apply the same look-alike fixes as the database.
    public static func normalizeCode(_ raw: String) -> String {
        let filtered = raw.unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }
        let upper = String(String.UnicodeScalarView(filtered)).uppercased()
        return String(upper.map { ch -> Character in
            switch ch {
            case "O": return "0"
            case "I", "L": return "1"
            default: return ch
            }
        })
    }

    public static func isValidCode(_ raw: String) -> Bool {
        let c = normalizeCode(raw)
        return c.count == codeLength && c.allSatisfy { alphabet.contains($0) }
    }

    /// Shows a code as XXXXX-XXXXX so it is easy to read out loud.
    public static func prettyCode(_ code: String) -> String {
        let c = normalizeCode(code)
        guard c.count == codeLength else { return c }
        let mid = c.index(c.startIndex, offsetBy: 5)
        return "\(c[c.startIndex..<mid])-\(c[mid...])"
    }

    public static func joinUri(_ code: String) -> String {
        joinPrefix + normalizeCode(code)
    }

    /// Returns the normalised code from a scanned QR text, or nil if it is not a Guardian Flow join link.
    public static func codeFromScan(_ text: String?) -> String? {
        guard let text else { return nil }
        let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard t.lowercased().hasPrefix(joinPrefix.lowercased()) else { return nil }
        let code = normalizeCode(String(t.dropFirst(joinPrefix.count)))
        return isValidCode(code) ? code : nil
    }

    public static func isValidPin(_ pin: String) -> Bool {
        pin.count == pinLength && pin.allSatisfy { $0.isNumber }
    }

    /// "14:59" style countdown. Never negative.
    public static func formatCountdown(_ secondsLeft: Int) -> String {
        let s = max(secondsLeft, 0)
        return String(format: "%d:%02d", s / 60, s % 60)
    }
}

/// Counts wrong PIN tries like the database does. After too many wrong tries the request is cancelled.
public final class PinGuard {
    public enum Result { case approved, wrong, invalidFormat, locked }

    private let correctPin: String
    private let maxTries: Int
    public private(set) var wrongTries: Int = 0
    public private(set) var locked: Bool = false

    public init(correctPin: String, maxTries: Int = PairingRules.maxPinTries) {
        self.correctPin = correctPin
        self.maxTries = maxTries
    }

    public var triesLeft: Int { max(maxTries - wrongTries, 0) }

    @discardableResult
    public func submit(_ pin: String) -> Result {
        if locked { return .locked }
        if !PairingRules.isValidPin(pin) { return .invalidFormat }
        if pin == correctPin { return .approved }
        wrongTries += 1
        if wrongTries >= maxTries { locked = true }
        return locked ? .locked : .wrong
    }
}
