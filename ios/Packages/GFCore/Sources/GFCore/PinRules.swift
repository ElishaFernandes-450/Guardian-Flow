import Foundation
import CryptoKit

/// Pure rules for the app PIN and the idle lock. Mirrors Android's `PinRules.kt` exactly —
/// same thresholds, same lockout schedule — so the two apps behave identically. No UIKit here,
/// so this stays fast to unit-test.
public enum PinRules {
    public static let minLength = 4
    public static let maxLength = 8
    public static let iterations = 120_000

    public static func isValid(_ pin: String) -> Bool {
        pin.count >= minLength && pin.count <= maxLength && pin.allSatisfy { $0.isASCII && $0.isNumber }
    }

    /// Rejects PINs such as 0000, 1111, 1234 or 4321.
    public static func isWeak(_ pin: String) -> Bool {
        if pin.isEmpty { return true }
        let chars = Array(pin)
        if chars.allSatisfy({ $0 == chars[0] }) { return true }
        let digits = chars.compactMap { $0.wholeNumberValue }
        guard digits.count == chars.count else { return true }
        let up = zip(digits, digits.dropFirst()).allSatisfy { $1 - $0 == 1 }
        let down = zip(digits, digits.dropFirst()).allSatisfy { $0 - $1 == 1 }
        return up || down
    }

    /// After 5 wrong tries in a row the PIN is locked: 30 s, then 60 s, 120 s ... never more than 15 minutes.
    public static func lockoutSeconds(failures: Int) -> Int {
        if failures < 5 { return 0 }
        let shift = min(failures - 5, 5)
        let s = 30 << shift
        return min(s, 900)
    }

    public static func newSalt() -> Data {
        var bytes = [UInt8](repeating: 0, count: 16)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        return Data(bytes)
    }

    /// Slow one-way scrambling of the PIN (PBKDF2-HMAC-SHA256). The PIN itself is never stored.
    public static func hash(_ pin: String, salt: Data) -> Data {
        pbkdf2HmacSHA256(password: Data(pin.utf8), salt: salt, iterations: iterations, keyLength: 32)
    }

    public static func matches(_ pin: String, salt: Data, expected: Data) -> Bool {
        constantTimeEquals(hash(pin, salt: salt), expected)
    }

    /// True when nobody has touched the screen for the whole timeout.
    public static func idleExpired(idleMs: Int64, timeoutMinutes: Int) -> Bool {
        idleMs >= Int64(timeoutMinutes) * 60_000
    }
}

private func pbkdf2HmacSHA256(password: Data, salt: Data, iterations: Int, keyLength: Int) -> Data {
    let hLen = 32
    let numBlocks = Int((Double(keyLength) / Double(hLen)).rounded(.up))
    let key = SymmetricKey(data: password)
    var output = Data()
    for i in 1...max(numBlocks, 1) {
        let intBlock = withUnsafeBytes(of: UInt32(i).bigEndian) { Data($0) }
        var u = Data(HMAC<SHA256>.authenticationCode(for: salt + intBlock, using: key))
        var t = u
        if iterations > 1 {
            for _ in 1..<iterations {
                u = Data(HMAC<SHA256>.authenticationCode(for: u, using: key))
                t = Data(zip(t, u).map { $0 ^ $1 })
            }
        }
        output.append(t)
    }
    return output.prefix(keyLength)
}

private func constantTimeEquals(_ a: Data, _ b: Data) -> Bool {
    guard a.count == b.count else { return false }
    var diff: UInt8 = 0
    for i in 0..<a.count { diff |= a[a.startIndex + i] ^ b[b.startIndex + i] }
    return diff == 0
}
