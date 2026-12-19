import Foundation

/// Whether the "forgot your phone's unlock code" recovery is already set up for this family.
/// Mirrors Android's `RecoveryStatus`. Never carries the code itself.
public struct RecoveryStatus: Equatable {
    public let enrolled: Bool
    public let createdAt: String?
}

/// A freshly generated recovery secret. Mirrors Android's `RecoveryEnrollment`. The secret is
/// returned exactly once - show it to the parent immediately and never fetch it again.
public struct RecoveryEnrollment: Equatable {
    public let secret: String
    public let otpauthUrl: String
    public let periodSeconds: Int
}

private enum RecoveryParseError: Error { case malformed }

public extension ParentFamily {
    /// Whether the phone-unlock recovery code is already set up (never returns the code itself).
    func recoveryStatus(familyId: String) async -> ApiResult<RecoveryStatus> {
        await client.rpc("family_recovery_status", args: ["fid": familyId]).map { any -> RecoveryStatus in
            let row = any as? [String: Any]
            let enrolled = (row?["enrolled"] as? Bool) ?? false
            let createdAt = row?["created_at"] as? String
            return RecoveryStatus(enrolled: enrolled, createdAt: createdAt)
        }
    }

    /// Sets up (or replaces) the code. Returns the secret ONCE - show it to the parent, never
    /// fetch it again.
    func recoveryEnroll(familyId: String) async -> ApiResult<RecoveryEnrollment> {
        await client.rpc("family_recovery_enroll", args: ["fid": familyId]).map { any throws -> RecoveryEnrollment in
            guard let row = any as? [String: Any],
                  let secret = row["secret"] as? String,
                  let otpauthUrl = row["otpauth_url"] as? String else { throw RecoveryParseError.malformed }
            return RecoveryEnrollment(secret: secret, otpauthUrl: otpauthUrl, periodSeconds: (row["period_sec"] as? Int) ?? 900)
        }
    }

    /// Confirms the parent copied the secret into their authenticator app correctly, without
    /// unlocking anything.
    func recoveryConfirm(familyId: String, code: String) async -> ApiResult<Bool> {
        await client.rpc("family_recovery_confirm", args: ["fid": familyId, "code": code]).map { any -> Bool in
            (any as? [String: Any])?["ok"] as? Bool ?? false
        }
    }
}
