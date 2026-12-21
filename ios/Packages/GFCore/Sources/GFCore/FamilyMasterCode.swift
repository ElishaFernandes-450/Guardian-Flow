import Foundation

/// A family-wide master unlock code: unlike the per-child parent access code (one-time, tied to
/// one child), this one works on any of the family's children's phones and stays valid until the
/// admin changes or clears it. Never carries the code itself - only whether one is set and how
/// long each use unlocks a phone for. Mirrors Android's `MasterCodeStatus`.
public struct MasterCodeStatus: Equatable {
    public let isSet: Bool
    public let minutes: Int
}

public extension ParentFamily {
    /// Whether a master code is set, and how long each use unlocks a phone for. Admin only.
    func masterCodeStatus(familyId: String) async -> ApiResult<MasterCodeStatus> {
        await client.rpc("family_master_code_status", args: ["p_family_id": familyId]).map { any -> MasterCodeStatus in
            let row = any as? [String: Any]
            return MasterCodeStatus(isSet: (row?["is_set"] as? Bool) ?? false, minutes: (row?["minutes"] as? Int) ?? 60)
        }
    }

    /// Sets (or replaces) the family's master code. Admin only.
    func setMasterCode(familyId: String, code: String, minutes: Int) async -> ApiResult<Void> {
        await client.rpc("set_family_master_code", args: ["p_family_id": familyId, "p_code": code, "p_minutes": minutes]).map { _ in () }
    }

    /// Turns the master code off, without affecting per-child access codes. Admin only.
    func clearMasterCode(familyId: String) async -> ApiResult<Void> {
        await client.rpc("clear_family_master_code", args: ["p_family_id": familyId]).map { _ in () }
    }
}
