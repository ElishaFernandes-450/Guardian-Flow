import Foundation

/// What a redeemed pairing code hands back: a device row was created on the server, waiting for
/// the parent to approve it. Mirrors Android's `Redeemed` data class.
public struct Redeemed: Equatable {
    public let deviceId: String
    public let pin: String
    public let expiresAt: Date
    public let childName: String
    public let familyName: String
}

/// What a confirmed pairing hands back once the parent has approved this phone. Mirrors
/// Android's `Linked` data class.
public struct Linked: Equatable {
    public let deviceId: String
    public let childId: String
    public let familyId: String
    public let childName: String
}

/// Where this phone's linking actually stands, read from its own device row (the database only
/// ever shows a child phone its own row). Mirrors Android's `PendingState` enum.
public enum PendingState: Equatable {
    case missing
    case waiting
    case approved
    case active
}

/// Keeps one random id for this install (so reinstalling the Kids app on the same phone can
/// replace its old device row instead of creating a duplicate). Mirrors Android's
/// `ChildRepo.installId()`, which does the same thing with SharedPreferences.
public protocol InstallIdStore: AnyObject {
    var installId: String? { get set }
}

public final class InMemoryInstallIdStore: InstallIdStore {
    public var installId: String?
    public init() {}
}

#if canImport(Foundation) && !os(Linux)
public final class UserDefaultsInstallIdStore: InstallIdStore {
    private let key = "gf_install_id"
    private let defaults: UserDefaults
    public init(defaults: UserDefaults = .standard) { self.defaults = defaults }
    public var installId: String? {
        get { defaults.string(forKey: key) }
        set { defaults.set(newValue, forKey: key) }
    }
}
#endif

/// The Kids app's own side of pairing a phone to a family: redeem the code the parent shows,
/// wait for approval, then confirm. A focused Swift port of Android's `ChildRepo` (the pairing-
/// related methods only; usage upload and heartbeat are not ported yet).
public actor ChildPairing {
    private let client: SupabaseClient
    private let installStore: InstallIdStore

    public init(client: SupabaseClient, installStore: InstallIdStore) {
        self.client = client
        self.installStore = installStore
    }

    private func installId() -> String {
        if let existing = installStore.installId { return existing }
        let id = UUID().uuidString
        installStore.installId = id
        return id
    }

    /// Redeems the code the parent shows on their phone. Always starts from a fresh anonymous
    /// session first, so an old, unrelated login can never be reused.
    public func redeem(code: String, deviceName: String, model: String, osVersion: String, appVersion: String) async -> ApiResult<Redeemed> {
        guard await client.isConfigured else {
            return .err(code: "not_configured", message: ErrorText.friendly(code: "not_configured", rawMessage: nil, httpStatus: 0))
        }
        await client.signOutLocal()
        if case .err(let c, let m, let s) = await client.signInAnonymously() {
            return .err(code: c, message: m, httpStatus: s)
        }
        let args: [String: Any] = [
            "p_code": code,
            "p_device_name": deviceName,
            "p_platform": "ios",
            "p_model": model,
            "p_os_version": osVersion,
            "p_app_version": appVersion,
            "p_install_id": installId(),
        ]
        let r = await client.rpc("redeem_pairing_code", args: args)
        switch r {
        case .err(let c, let m, let s):
            await client.signOutLocal()
            return .err(code: c, message: m, httpStatus: s)
        case .ok(let value):
            guard let o = value as? [String: Any], (o["ok"] as? Bool) == true,
                  let deviceId = o["device_id"] as? String,
                  let pin = o["pin"] as? String,
                  let expiresAtStr = o["expires_at"] as? String,
                  let expiresAt = parseIso8601(expiresAtStr) else {
                await client.signOutLocal()
                let e = (value as? [String: Any])?["error"] as? String
                let code = (e?.isEmpty == false) ? e! : "bad_response"
                return .err(code: code, message: ErrorText.friendly(code: code, rawMessage: nil, httpStatus: 0))
            }
            let childName = (o["child_name"] as? String) ?? ""
            let familyName = (o["family_name"] as? String) ?? ""
            return .ok(Redeemed(deviceId: deviceId, pin: pin, expiresAt: expiresAt, childName: childName, familyName: familyName))
        }
    }

    /// Looks at this phone's own device row.
    public func pendingState() async -> ApiResult<PendingState> {
        let r = await client.select(table: "devices", query: "select=id,status,approved_at,pending_expires_at&limit=1")
        switch r {
        case .err(let c, let m, let s): return .err(code: c, message: m, httpStatus: s)
        case .ok(let rows):
            guard let o = rows.first as? [String: Any] else { return .ok(.missing) }
            let status = o["status"] as? String
            if status == "active" { return .ok(.active) }
            if status == "pending" {
                let expiresAt = (o["pending_expires_at"] as? String).flatMap(parseIso8601)
                if let expiresAt, expiresAt < Date() { return .ok(.missing) }
                let approvedAtIsNull = (o["approved_at"] == nil) || (o["approved_at"] is NSNull)
                return .ok(approvedAtIsNull ? .waiting : .approved)
            }
            return .ok(.missing)
        }
    }

    public func confirm() async -> ApiResult<Linked> {
        let r = await client.rpc("confirm_device_pairing")
        switch r {
        case .err(let c, let m, let s): return .err(code: c, message: m, httpStatus: s)
        case .ok(let value):
            guard let o = value as? [String: Any], (o["ok"] as? Bool) == true,
                  let deviceId = o["device_id"] as? String,
                  let childId = o["child_id"] as? String,
                  let familyId = o["family_id"] as? String else {
                let e = (value as? [String: Any])?["error"] as? String
                let code = (e?.isEmpty == false) ? e! : "bad_response"
                return .err(code: code, message: ErrorText.friendly(code: code, rawMessage: nil, httpStatus: 0))
            }
            let childName = (o["child_name"] as? String) ?? ""
            return .ok(Linked(deviceId: deviceId, childId: childId, familyId: familyId, childName: childName))
        }
    }

    public func decline() async -> ApiResult<Void> {
        let r = await client.rpc("decline_device_pairing")
        await client.signOutLocal()
        switch r {
        case .err(let c, let m, let s): return .err(code: c, message: m, httpStatus: s)
        case .ok: return .ok(())
        }
    }

    /// Whether this install still has a stored, usable session - i.e. whether it was linked
    /// before and hasn't been signed out locally since. Doesn't by itself confirm the parent
    /// hasn't unlinked the phone server-side; call `pendingState()` for that.
    public func hasSession() async -> Bool { await client.hasSession }

    /// Tells the server this phone is still here and working. Mirrors Android's
    /// `ChildRepo.heartbeat` - same RPC, same argument names - except the permissions object is
    /// always empty for now: this phone has no enforcement switches yet to report on (see
    /// ios/README.md), so sending none is the honest state, not a placeholder.
    public func heartbeat(battery: Int?, appVersion: String, osVersion: String, model: String) async -> ApiResult<Void> {
        var args: [String: Any] = [
            "p_permissions": [String: Any](),
            "p_app_version": appVersion,
            "p_os_version": osVersion,
            "p_model": model,
            "p_synced": true,
        ]
        if let battery, (0...100).contains(battery) { args["p_battery"] = battery }
        return (await client.rpc("device_heartbeat", args: args)).map { _ in () }
    }
}

private func parseIso8601(_ s: String) -> Date? {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    if let d = f.date(from: s) { return d }
    f.formatOptions = [.withInternetDateTime]
    return f.date(from: s)
}
