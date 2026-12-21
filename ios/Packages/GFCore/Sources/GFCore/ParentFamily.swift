import Foundation

/// Who is signed in and what family (if any) they belong to. Mirrors Android's `Me`.
public struct Me: Equatable {
    public let email: String?
    public let verified: Bool
    public let familyId: String?
    public let familyName: String?
    public let role: String?
}

/// Mirrors Android's `ChildRow`.
public struct ChildRow: Equatable, Hashable, Identifiable {
    public let id: String
    public let name: String
    public let dailyLimitMinutes: Int?
    public let locationSharing: Bool
    public init(id: String, name: String, dailyLimitMinutes: Int?, locationSharing: Bool = false) {
        self.id = id; self.name = name; self.dailyLimitMinutes = dailyLimitMinutes; self.locationSharing = locationSharing
    }
}

/// Mirrors Android's `DeviceRow` (the fields a parent cares about while adding a phone; controls
/// like lock/limits aren't ported yet).
public struct DeviceRow: Equatable, Identifiable {
    public let id: String
    public let childId: String
    public let name: String
    public let status: String
    public let approved: Bool
    public let pendingExpires: Date?
    /// When the phone last checked in with the server. Nil if it never has (or the field wasn't asked for).
    public let lastSeen: Date?
    /// True if every permission the phone has reported is turned on, false if any is off, nil if it has
    /// reported none yet. Mirrors Android's own `switchesOk` derivation from the `permissions` column.
    public let switchesOk: Bool?
    public let battery: Int?
    public let appVersion: String?

    public init(id: String, childId: String, name: String, status: String, approved: Bool, pendingExpires: Date?,
                lastSeen: Date? = nil, switchesOk: Bool? = nil, battery: Int? = nil, appVersion: String? = nil) {
        self.id = id; self.childId = childId; self.name = name; self.status = status
        self.approved = approved; self.pendingExpires = pendingExpires
        self.lastSeen = lastSeen; self.switchesOk = switchesOk; self.battery = battery; self.appVersion = appVersion
    }

    public var isPending: Bool { status == "pending" }
    public var isActive: Bool { status == "active" }
}

/// A freshly created pairing code to show the child. Mirrors Android's `NewCode`.
public struct NewCode: Equatable {
    public let code: String
    public let expiresAt: Date
}

/// Result of approving a device with its PIN. Mirrors Android's `Approval`.
public struct Approval: Equatable {
    public let ok: Bool
    public let error: String?
    public let attemptsLeft: Int?
}

/// Everything the parent app asks the database, for the slice this is ported so far: who's
/// signed in, the family's children, and adding/approving a child's phone. The rest of Android's
/// `ParentRepo` (controls, location, activity log, invites, sessions, etc.) is not ported yet -
/// see ios/README.md. The database's own row-level-security rules decide what is actually
/// allowed, same as every other call in this app.
public actor ParentFamily {
    let client: SupabaseClient
    public init(client: SupabaseClient) { self.client = client }

    public func me() async -> ApiResult<Me> {
        (await client.rpc("get_my_context")).map { value in
            guard let j = value as? [String: Any] else { throw DecodeError.malformed }
            return Me(email: j["email"] as? String,
                      verified: (j["email_verified"] as? Bool) ?? false,
                      familyId: j["family_id"] as? String,
                      familyName: j["family_name"] as? String,
                      role: j["role"] as? String)
        }
    }

    public func createFamily(name: String) async -> ApiResult<String> {
        let r = await client.rpc("create_my_family", args: ["p_name": name.trimmingCharacters(in: .whitespaces)])
        switch r {
        case .err(let c, let m, let s): return .err(code: c, message: m, httpStatus: s)
        case .ok(let value):
            // The database returns this id as a bare JSON string.
            guard let id = value as? String else { return .err(code: "bad_response", message: ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 0)) }
            // Make "today" mean the same thing to the database and to the family's phones.
            let tz = TimeZone.current.identifier
            _ = await client.update(table: "families", filter: "id=eq.\(id)", body: ["timezone": tz])
            return .ok(id)
        }
    }

    public func children() async -> ApiResult<[ChildRow]> {
        (await client.select(table: "children", query: "select=id,name,daily_limit_minutes,location_sharing_enabled&order=created_at.asc"))
            .map { rows in
                try rows.map { row -> ChildRow in
                    guard let o = row as? [String: Any], let id = o["id"] as? String, let name = o["name"] as? String else {
                        throw DecodeError.malformed
                    }
                    return ChildRow(id: id, name: name,
                                     dailyLimitMinutes: o["daily_limit_minutes"] as? Int,
                                     locationSharing: (o["location_sharing_enabled"] as? Bool) ?? false)
                }
            }
    }

    public func addChild(familyId: String, name: String) async -> ApiResult<ChildRow> {
        let r = await client.insert(table: "children", row: ["family_id": familyId, "name": name.trimmingCharacters(in: .whitespaces)])
        switch r {
        case .err(let c, let m, let s): return .err(code: c, message: m, httpStatus: s)
        case .ok(let rows):
            guard let o = rows.first as? [String: Any], let id = o["id"] as? String, let name = o["name"] as? String else {
                return .err(code: "bad_response", message: ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 0))
            }
            return .ok(ChildRow(id: id, name: name, dailyLimitMinutes: nil))
        }
    }

    /// Removes the child, their linked phones and their saved screen-time records. Only a family admin may do this.
    public func deleteChild(_ childId: String) async -> ApiResult<Void> {
        await client.delete(table: "children", filter: "id=eq.\(childId)")
    }

    /// Permanently deletes the signed-in account. The database needs the account's own email typed to confirm.
    public func deleteAccount(confirmEmail: String) async -> ApiResult<Void> {
        await client.rpc("delete_my_account", args: ["p_confirm_email": confirmEmail.trimmingCharacters(in: .whitespaces)]).map { _ in () }
    }

    public func devices() async -> ApiResult<[DeviceRow]> {
        (await client.select(table: "devices", query: "select=id,child_id,name,status,last_seen_at,approved_at,pending_expires_at,battery_level,permissions,app_version&status=neq.revoked&order=created_at.asc"))
            .map { rows in
                let now = Date()
                return try rows.compactMap { row -> DeviceRow? in
                    guard let o = row as? [String: Any],
                          let id = o["id"] as? String,
                          let childId = o["child_id"] as? String,
                          let name = o["name"] as? String,
                          let status = o["status"] as? String else {
                        throw DecodeError.malformed
                    }
                    let pendingExpires = (o["pending_expires_at"] as? String).flatMap(parseIso8601GF)
                    // A pending row whose code already expired is as good as gone - don't show it.
                    if status == "pending", let pendingExpires, pendingExpires < now { return nil }
                    let approved = !((o["approved_at"] == nil) || (o["approved_at"] is NSNull))
                    let lastSeen = (o["last_seen_at"] as? String).flatMap(parseIso8601GF)
                    let battery = (o["battery_level"] as? NSNumber)?.intValue
                    let appVersion = o["app_version"] as? String
                    var switchesOk: Bool? = nil
                    if let perms = o["permissions"] as? [String: Any], !perms.isEmpty {
                        switchesOk = perms.values.allSatisfy { ($0 as? NSNumber)?.boolValue ?? (($0 as? Bool) ?? false) }
                    }
                    return DeviceRow(id: id, childId: childId, name: name, status: status, approved: approved,
                                      pendingExpires: pendingExpires, lastSeen: lastSeen, switchesOk: switchesOk,
                                      battery: battery, appVersion: appVersion)
                }
            }
    }

    public func createCode(childId: String) async -> ApiResult<NewCode> {
        let r = await client.rpc("create_pairing_code", args: ["p_child_id": childId])
        switch r {
        case .err(let c, let m, let s): return .err(code: c, message: m, httpStatus: s)
        case .ok(let value):
            // The database may return this as a bare object or as a one-row array, depending on
            // how the RPC is declared server-side - accept either, same as Android does.
            let o: [String: Any]?
            if let arr = value as? [Any] { o = arr.first as? [String: Any] } else { o = value as? [String: Any] }
            guard let o, let code = o["pairing_code"] as? String, let expiresStr = o["code_expires_at"] as? String, let expiresAt = parseIso8601GF(expiresStr) else {
                return .err(code: "bad_response", message: ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 0))
            }
            return .ok(NewCode(code: code, expiresAt: expiresAt))
        }
    }

    /// `ok == true` when approved. Otherwise `error` is a short word and `attemptsLeft` may be set.
    public func approve(deviceId: String, pin: String) async -> ApiResult<Approval> {
        (await client.rpc("approve_device_pairing", args: ["p_device_id": deviceId, "p_pin": pin]))
            .map { value in
                guard let o = value as? [String: Any] else { throw DecodeError.malformed }
                return Approval(ok: (o["ok"] as? Bool) ?? false,
                                 error: o["error"] as? String,
                                 attemptsLeft: o["attempts_left"] as? Int)
            }
    }

    public func revoke(deviceId: String) async -> ApiResult<Void> {
        await client.rpc("revoke_device", args: ["p_device_id": deviceId]).map { _ in () }
    }

    /// Finds the person's verified authenticator-app factor, or nil when two-step login is off.
    public func verifiedFactor() async -> ApiResult<MfaFactor?> {
        switch await client.mfaFactors() {
        case .ok(let factors): return .ok(factors.first { $0.type == "totp" && $0.status == "verified" })
        case .err(let code, let message, let httpStatus): return .err(code: code, message: message, httpStatus: httpStatus)
        }
    }
}

private enum DecodeError: Error { case malformed }

func parseIso8601GF(_ s: String) -> Date? {
    let f = ISO8601DateFormatter()
    f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    if let d = f.date(from: s) { return d }
    f.formatOptions = [.withInternetDateTime]
    return f.date(from: s)
}
