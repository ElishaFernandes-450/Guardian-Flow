import Foundation

/// The lock/bonus-time part of a child's saved controls (the `child_controls` table). A
/// focused slice of Android's `Controls` data class — the parts a parent changes most often day
/// to day. Weekly schedules, downtime, school hours, web filter and emergency contacts are not
/// ported yet.
public struct ChildControls: Equatable {
    public let lockedAt: Date?
    public let bonusUntil: Date?

    public var isLocked: Bool { lockedAt != nil }
    public func isBonusActive(now: Date = Date()) -> Bool { (bonusUntil ?? .distantPast) > now }
}

public extension ParentFamily {
    /// Reads the child's saved controls. `nil` means the row doesn't exist yet (a brand-new
    /// child whose controls haven't been touched) - treat that the same as "nothing is on".
    func controls(childId: String) async -> ApiResult<ChildControls?> {
        (await client.select(table: "child_controls", query: "select=locked_at,bonus_until&child_id=eq.\(childId)"))
            .map { rows -> ChildControls? in
                guard let o = rows.first as? [String: Any] else { return nil }
                return ChildControls(lockedAt: (o["locked_at"] as? String).flatMap(parseIso8601GF),
                                      bonusUntil: (o["bonus_until"] as? String).flatMap(parseIso8601GF))
            }
    }

    /// Locks or unlocks the phone right now (the Kids app enforces this once it polls for it -
    /// not ported to iOS yet; this just saves the parent's intent).
    func setLocked(childId: String, on: Bool) async -> ApiResult<Void> {
        await client.update(table: "child_controls", filter: "child_id=eq.\(childId)",
                                body: ["locked_at": on ? isoNow() : NSNull()])
    }

    /// Giving bonus time also unlocks a manually locked phone, same as Family Link. `minutes:
    /// nil` cancels any bonus time already running.
    func setBonus(childId: String, minutes: Int?) async -> ApiResult<Void> {
        var body: [String: Any] = ["bonus_until": minutes.map { isoFromNow(seconds: $0 * 60) } ?? NSNull()]
        if minutes != nil { body["locked_at"] = NSNull() }
        return await client.update(table: "child_controls", filter: "child_id=eq.\(childId)", body: body)
    }

    func setDailyLimit(childId: String, minutes: Int?) async -> ApiResult<Void> {
        await client.update(table: "children", filter: "id=eq.\(childId)", body: ["daily_limit_minutes": minutes ?? NSNull()])
    }

    func setLocationSharing(childId: String, on: Bool) async -> ApiResult<Void> {
        await client.update(table: "children", filter: "id=eq.\(childId)", body: ["location_sharing_enabled": on])
    }

    func renameDevice(deviceId: String, name: String) async -> ApiResult<Void> {
        await client.update(table: "devices", filter: "id=eq.\(deviceId)", body: ["name": name.trimmingCharacters(in: .whitespaces)])
    }
}

private func isoNow() -> String { ISO8601DateFormatter().string(from: Date()) }
private func isoFromNow(seconds: Int) -> String { ISO8601DateFormatter().string(from: Date().addingTimeInterval(TimeInterval(seconds))) }
