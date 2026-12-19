import Foundation

/// The family's configured timezone, learned once per app session from the database and cached
/// here, so "today" means the same thing across this whole app (daily-limit overrides, usage
/// totals, the activity log) as it does in the database and on the child's own phone — instead of
/// each screen silently defaulting to whichever timezone this parent's own device happens to be
/// set to, which can disagree with the family's zone (travel, a misconfigured clock, or a family
/// that spans regions). Mirrors Android's `FamilyZone`.
public enum FamilyZone {
    private static var stored: TimeZone = .current
    public static var current: TimeZone { stored }
    public static func set(_ identifier: String?) {
        if let identifier, let zone = TimeZone(identifier: identifier) {
            stored = zone
        } else {
            stored = .current
        }
    }
}

/// One app session in the silent text log: which app was open and what its on-screen title said.
/// No picture is ever part of this. Mirrors Android's `ActivityRow`.
public struct ActivityRow: Equatable, Identifiable {
    public let packageId: String
    public let appName: String
    public let title: String
    public let startedAt: Date
    public let endedAt: Date
    public var id: String { "\(packageId)-\(startedAt.timeIntervalSince1970)" }
}

public extension ParentFamily {
    /// The family's own configured timezone, read straight from the database (RLS lets any family
    /// member read their own family's row).
    func familyTimezone(familyId: String) async -> ApiResult<String?> {
        (await client.select(table: "families", query: "select=timezone&id=eq.\(familyId)"))
            .map { rows in (rows.first as? [String: Any])?["timezone"] as? String }
    }

    /// The silent text log for one day, in the family's own timezone, newest first. No picture is
    /// ever part of this. `day` can be any instant within the day you want (for example, noon
    /// today) — only its calendar date in `zone` matters.
    func activityLog(childId: String, day: Date, zone: TimeZone = FamilyZone.current) async -> ApiResult<[ActivityRow]> {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let from = calendar.startOfDay(for: day)
        let to = calendar.date(byAdding: .day, value: 1, to: from) ?? from.addingTimeInterval(86_400)
        let formatter = ISO8601DateFormatter()
        formatter.formatOptions = [.withInternetDateTime]
        let fromText = formatter.string(from: from)
        let toText = formatter.string(from: to)
        return (await client.select(
            table: "app_activity_log",
            query: "select=package_id,app_name,title,started_at,ended_at&child_id=eq.\(childId)&started_at=gte.\(fromText)&started_at=lt.\(toText)&order=started_at.desc&limit=300"
        )).map { rows in
            rows.compactMap { any -> ActivityRow? in
                guard let row = any as? [String: Any],
                      let startedText = row["started_at"] as? String,
                      let endedText = row["ended_at"] as? String,
                      let started = parseIso8601GF(startedText),
                      let ended = parseIso8601GF(endedText) else { return nil }
                let packageId = (row["package_id"] as? String) ?? ""
                let appName = (row["app_name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? packageId
                return ActivityRow(packageId: packageId, appName: appName, title: (row["title"] as? String) ?? "",
                                    startedAt: started, endedAt: ended)
            }
        }
    }
}
