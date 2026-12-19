import Foundation

/// One signed-in session on this account (a phone or browser that is or was signed in). Mirrors
/// Android's `SessionRow`.
public struct SessionRow: Equatable, Identifiable {
    public let id: String
    public let created: Date?
    public let updated: Date?
    public let device: String
    public let ip: String?
    public let isCurrent: Bool
}

/// A person who can sign in to this family's account. Mirrors Android's `FamilyMember`.
public struct FamilyMember: Equatable, Identifiable {
    public let userId: String
    public let email: String
    public let name: String?
    public let role: String
    public let isMe: Bool
    public var id: String { userId }
}

/// An invitation to join this family, sent but not yet accepted (or already used/expired).
/// Mirrors Android's `InviteRow`.
public struct InviteRow: Equatable, Identifiable {
    public let id: String
    public let email: String
    public let role: String
    public let status: String
    public let expires: Date?
}

/// A freshly created invitation. Mirrors Android's `NewInvite`.
public struct NewInvite: Equatable {
    public let token: String
    public let expires: Date
}

/// The child's last known location, if location sharing is on and a phone has reported one.
/// Mirrors Android's `LocPoint`.
public struct LocPoint: Equatable {
    public let lat: Double
    public let lng: Double
    public let accuracyMeters: Double?
    public let recordedAt: Date?
}

/// Something the app wants to tell the parent (mirrors Android's `notifications` table rows via
/// `Notice`).
public struct Notice: Equatable, Identifiable {
    public let title: String
    public let body: String
    public let createdAt: Date?
    public var id: String { "\(title)-\(createdAt?.timeIntervalSince1970 ?? 0)" }
}

public extension ParentFamily {
    /// Every device/browser currently or previously signed in to this account.
    func sessions() async -> ApiResult<[SessionRow]> {
        (await client.rpc("list_my_sessions")).map { any -> [SessionRow] in
            guard let rows = any as? [Any] else { return [] }
            return rows.compactMap { item -> SessionRow? in
                guard let row = item as? [String: Any], let id = row["id"] as? String else { return nil }
                let userAgent = (row["user_agent"] as? String) ?? ""
                let device = deviceLabel(fromUserAgent: userAgent)
                return SessionRow(
                    id: id,
                    created: (row["created_at"] as? String).flatMap(parseIso8601GF),
                    updated: (row["updated_at"] as? String).flatMap(parseIso8601GF),
                    device: device,
                    ip: row["ip"] as? String,
                    isCurrent: (row["is_current"] as? Bool) ?? false
                )
            }
        }
    }

    func revokeSession(id: String) async -> ApiResult<Void> {
        await client.rpc("revoke_my_session", args: ["p_session_id": id]).map { _ in () }
    }

    /// Everyone who can sign in to this family's account.
    func familyMembers() async -> ApiResult<[FamilyMember]> {
        (await client.rpc("list_family_members")).map { any -> [FamilyMember] in
            guard let rows = any as? [Any] else { return [] }
            return rows.compactMap { item -> FamilyMember? in
                guard let row = item as? [String: Any], let userId = row["user_id"] as? String else { return nil }
                return FamilyMember(
                    userId: userId, email: (row["email"] as? String) ?? "",
                    name: row["display_name"] as? String, role: (row["role"] as? String) ?? "parent",
                    isMe: (row["is_me"] as? Bool) ?? false
                )
            }
        }
    }

    /// Invitations sent so far (pending, accepted or expired).
    func familyInvites() async -> ApiResult<[InviteRow]> {
        (await client.rpc("list_family_invites")).map { any -> [InviteRow] in
            guard let rows = any as? [Any] else { return [] }
            return rows.compactMap { item -> InviteRow? in
                guard let row = item as? [String: Any], let id = row["id"] as? String else { return nil }
                return InviteRow(
                    id: id, email: (row["email"] as? String) ?? "", role: (row["role"] as? String) ?? "parent",
                    status: (row["status"] as? String) ?? "", expires: (row["expires_at"] as? String).flatMap(parseIso8601GF)
                )
            }
        }
    }

    /// Invites someone by email to co-manage this family. Returns a one-time token for them to
    /// redeem (shared out of band - email, text, etc. - not sent by this call).
    func createInvite(email: String, role: String) async -> ApiResult<NewInvite> {
        await client.rpc("create_family_invite", args: ["p_email": email.trimmingCharacters(in: .whitespaces), "p_role": role])
            .map { any throws -> NewInvite in
                guard let row = firstRow(any),
                      let token = row["invite_token"] as? String,
                      let expiresText = row["invite_expires_at"] as? String,
                      let expires = parseIso8601GF(expiresText) else { throw AdminParseError.malformed }
                return NewInvite(token: token, expires: expires)
            }
    }

    func revokeInvite(id: String) async -> ApiResult<Void> {
        await client.rpc("revoke_family_invite", args: ["p_invite_id": id]).map { _ in () }
    }

    func removeMember(userId: String) async -> ApiResult<Void> {
        await client.rpc("remove_member", args: ["p_user_id": userId]).map { _ in () }
    }

    func setMemberRole(userId: String, role: String) async -> ApiResult<Void> {
        await client.rpc("set_member_role", args: ["p_user_id": userId, "p_role": role]).map { _ in () }
    }

    /// Redeems an invite token this account received, joining that family.
    func acceptInvite(token: String) async -> ApiResult<Void> {
        await client.rpc("accept_family_invite", args: ["p_token": token.trimmingCharacters(in: .whitespaces)]).map { _ in () }
    }

    /// The child's last reported location, if location sharing is on. `nil` means none has been
    /// reported yet (not an error).
    func latestLocation(childId: String) async -> ApiResult<LocPoint?> {
        (await client.select(table: "latest_child_locations", query: "select=lat,lng,accuracy_m,recorded_at&child_id=eq.\(childId)"))
            .map { rows -> LocPoint? in
                guard let row = rows.first as? [String: Any],
                      let lat = row["lat"] as? Double, let lng = row["lng"] as? Double else { return nil }
                return LocPoint(lat: lat, lng: lng, accuracyMeters: row["accuracy_m"] as? Double,
                                 recordedAt: (row["recorded_at"] as? String).flatMap(parseIso8601GF))
            }
    }

    /// The most recent things the app wants to tell this parent, newest first.
    func notices() async -> ApiResult<[Notice]> {
        (await client.select(table: "notifications", query: "select=title,body,created_at&order=created_at.desc&limit=20"))
            .map { rows in
                rows.compactMap { any -> Notice? in
                    guard let row = any as? [String: Any] else { return nil }
                    return Notice(title: (row["title"] as? String) ?? "", body: (row["body"] as? String) ?? "",
                                  createdAt: (row["created_at"] as? String).flatMap(parseIso8601GF))
                }
            }
    }
}

private enum AdminParseError: Error { case malformed }

private func firstRow(_ any: Any?) -> [String: Any]? {
    if let array = any as? [Any] { return array.first as? [String: Any] }
    return any as? [String: Any]
}

/// Pulls the parenthesized device part out of a user-agent string (mirrors Android's regex),
/// falling back to the whole string, or "Unknown device" if there's nothing usable.
private func deviceLabel(fromUserAgent userAgent: String) -> String {
    if let range = userAgent.range(of: #"\(([^)]*)\)"#, options: .regularExpression) {
        let inside = userAgent[range].dropFirst().dropLast()
        if !inside.trimmingCharacters(in: .whitespaces).isEmpty { return String(inside) }
    }
    return userAgent.isEmpty ? "Unknown device" : userAgent
}
