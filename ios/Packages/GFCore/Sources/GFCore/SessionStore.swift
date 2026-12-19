import Foundation
#if canImport(Security)
import Security
#endif

/// Keeps the sign-in tokens. Mirrors Android's `SessionStore` interface exactly (same three
/// fields, same `clear()`), so the networking logic in `SupabaseClient` behaves identically on
/// either platform regardless of where the tokens actually live.
public protocol SessionStore: AnyObject {
    var accessToken: String? { get set }
    var refreshToken: String? { get set }
    var userId: String? { get set }
    func clear()
}

/// Simple in-process store — used by unit tests and SwiftUI previews. Not for the real app
/// (tokens would vanish whenever the app is relaunched); see `KeychainSessionStore` for that.
public final class InMemorySessionStore: SessionStore {
    public var accessToken: String?
    public var refreshToken: String?
    public var userId: String?
    public init() {}
    public func clear() { accessToken = nil; refreshToken = nil; userId = nil }
}

#if canImport(Security)
/// Keeps the sign-in tokens in the iOS Keychain (`kSecAttrAccessibleAfterFirstUnlock`, not
/// synced to iCloud) instead of UserDefaults, since these tokens are equivalent to a password.
/// `name` keeps the Parent and Kids apps' sessions from colliding with each other if they are
/// ever built into the same process (for example, in a unit test host) — in production they are
/// always separate apps with separate Keychains regardless.
public final class KeychainSessionStore: SessionStore {
    private let service: String

    public init(name: String) { self.service = "com.guardianflow.session." + name }

    public var accessToken: String? {
        get { read("access") }
        set { write("access", newValue) }
    }
    public var refreshToken: String? {
        get { read("refresh") }
        set { write("refresh", newValue) }
    }
    public var userId: String? {
        get { read("uid") }
        set { write("uid", newValue) }
    }

    public func clear() {
        accessToken = nil
        refreshToken = nil
        userId = nil
    }

    private func query(_ account: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword,
         kSecAttrService as String: service,
         kSecAttrAccount as String: account]
    }

    private func read(_ account: String) -> String? {
        var q = query(account)
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var result: AnyObject?
        let status = SecItemCopyMatching(q as CFDictionary, &result)
        guard status == errSecSuccess, let data = result as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    private func write(_ account: String, _ value: String?) {
        let q = query(account)
        SecItemDelete(q as CFDictionary)
        guard let value, let data = value.data(using: .utf8) else { return }
        var add = q
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlock
        SecItemAdd(add as CFDictionary, nil)
    }
}
#endif
