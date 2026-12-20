import Foundation
import LocalAuthentication
import SwiftUI
import GFCore

/// The screen lock for the parent app. Only a real touch of the screen counts as activity.
/// Background refreshes, network calls and notifications never call `touch()`, so they cannot
/// keep the app unlocked. Mirrors Android's `AppLock` object.
@MainActor
final class AppLock: ObservableObject {
    static let shared = AppLock()
    @Published var locked = false
    /// True once this app process has decided whether to start locked.
    var started = false
    private var lastTouch = Date()

    func touch() { if !locked { lastTouch = Date() } }
    func idleMs() -> Int64 { Int64(Date().timeIntervalSince(lastTouch) * 1000) }
    func unlock() { lastTouch = Date(); locked = false }
}

enum PinCheck: Equatable {
    case ok
    case wrong(triesBeforeWait: Int)
    case wait(seconds: Int)
    case noPin
}

/// What the parent chose for the lock. Saved on this phone only (UserDefaults, same as Android's
/// plain SharedPreferences — the PIN is never stored itself, only a salted one-way hash via
/// `PinRules`, so there is nothing sensitive here to encrypt further). Mirrors Android's
/// `LockSettings` field for field.
final class LockSettings {
    static let timeouts = [1, 2, 5, 10]
    private let d = UserDefaults.standard
    private func k(_ s: String) -> String { "gf_parent_lock_" + s }

    var timeoutMin: Int {
        get {
            let v = d.object(forKey: k("timeout_min")) as? Int ?? 5
            return Self.timeouts.contains(v) ? v : 5
        }
        set { d.set(Self.timeouts.contains(newValue) ? newValue : 5, forKey: k("timeout_min")) }
    }
    var lockOnLeave: Bool {
        get { d.bool(forKey: k("lock_on_leave")) }
        set { d.set(newValue, forKey: k("lock_on_leave")) }
    }
    var biometric: Bool {
        get { d.bool(forKey: k("biometric")) }
        set { d.set(newValue, forKey: k("biometric")) }
    }
    var hasPin: Bool { d.string(forKey: k("pin_hash")) != nil }

    func setPin(_ pin: String) {
        let salt = PinRules.newSalt()
        d.set(salt.base64EncodedString(), forKey: k("pin_salt"))
        d.set(PinRules.hash(pin, salt: salt).base64EncodedString(), forKey: k("pin_hash"))
        d.set(0, forKey: k("pin_fail"))
        d.set(0.0, forKey: k("pin_wait_until"))
    }

    func clearPin() {
        d.removeObject(forKey: k("pin_salt")); d.removeObject(forKey: k("pin_hash"))
        d.set(0, forKey: k("pin_fail")); d.set(0.0, forKey: k("pin_wait_until"))
    }

    func waitSeconds() -> Int {
        let until = d.double(forKey: k("pin_wait_until"))
        return max(0, Int(until - Date().timeIntervalSince1970))
    }

    func checkPin(_ pin: String) -> PinCheck {
        guard let saltS = d.string(forKey: k("pin_salt")), let hashS = d.string(forKey: k("pin_hash")),
              let salt = Data(base64Encoded: saltS), let hash = Data(base64Encoded: hashS) else { return .noPin }
        let wait = waitSeconds()
        if wait > 0 { return .wait(seconds: wait) }
        if PinRules.matches(pin, salt: salt, expected: hash) {
            d.set(0, forKey: k("pin_fail")); d.set(0.0, forKey: k("pin_wait_until"))
            return .ok
        }
        let fails = d.integer(forKey: k("pin_fail")) + 1
        let lock = PinRules.lockoutSeconds(failures: fails)
        d.set(fails, forKey: k("pin_fail"))
        d.set(lock > 0 ? Date().timeIntervalSince1970 + Double(lock) : 0.0, forKey: k("pin_wait_until"))
        return lock > 0 ? .wait(seconds: lock) : .wrong(triesBeforeWait: 5 - fails)
    }
}

/// iOS's own answer to "can this phone check Face ID or Touch ID?"
func biometricStatus() -> String {
    let ctx = LAContext()
    var error: NSError?
    if ctx.canEvaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, error: &error) { return "ready" }
    switch error?.code {
    case LAError.biometryNotEnrolled.rawValue: return "Add Face ID or a fingerprint in the phone's Settings first."
    case LAError.biometryNotAvailable.rawValue: return "This phone has no Face ID or fingerprint sensor."
    default: return "This phone cannot use Face ID or Touch ID right now."
    }
}

/// Asks iOS to check Face ID / Touch ID. iOS does the check; this app never sees or stores any
/// face or fingerprint data. A pass only unlocks this screen on this phone. It is not a new login
/// with the server.
func askBiometric(title: String, onOk: @escaping () -> Void, onFail: @escaping (String) -> Void) {
    let ctx = LAContext()
    ctx.localizedFallbackTitle = "Use PIN or password"
    ctx.evaluatePolicy(.deviceOwnerAuthenticationWithBiometrics, localizedReason: title) { success, error in
        Task { @MainActor in
            if success { onOk() } else { onFail(error?.localizedDescription ?? "Face ID or Touch ID did not succeed.") }
        }
    }
}
