import Foundation

/// Seconds spent in one app on one day. Mirrors Android's `UsageApp`.
public struct UsageApp: Equatable, Identifiable {
    public let name: String
    public let seconds: Int
    public let packageId: String?
    public var id: String { packageId ?? name }
}

/// Total seconds used on one calendar day. Mirrors Android's `DayTotal`.
public struct DayTotal: Equatable, Identifiable {
    public let date: Date
    public let seconds: Int
    public var id: TimeInterval { date.timeIntervalSince1970 }
}

public extension ParentFamily {
    /// Per-app usage for one day, longest first.
    func usageForDay(childId: String, day: Date, zone: TimeZone = FamilyZone.current) async -> ApiResult<[UsageApp]> {
        let dateText = isoDate(day, zone: zone)
        return (await client.select(
            table: "app_usage_daily",
            query: "select=app_name,seconds,package_id&child_id=eq.\(childId)&usage_date=eq.\(dateText)&order=seconds.desc"
        )).map { rows in
            rows.compactMap { any -> UsageApp? in
                guard let row = any as? [String: Any],
                      let name = row["app_name"] as? String,
                      let seconds = row["seconds"] as? Int else { return nil }
                return UsageApp(name: name, seconds: seconds, packageId: row["package_id"] as? String)
            }
        }
    }

    /// Total seconds per day for the last `days` days ending on `today`, oldest first, with zero
    /// for days without data.
    func usageWeek(childId: String, today: Date, days: Int = 7, zone: TimeZone = FamilyZone.current) async -> ApiResult<[DayTotal]> {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let todayStart = calendar.startOfDay(for: today)
        guard let from = calendar.date(byAdding: .day, value: -(days - 1), to: todayStart) else {
            return .err(code: "bad_response", message: ErrorText.friendly(code: "bad_response", rawMessage: nil, httpStatus: 0))
        }
        let fromText = isoDate(from, zone: zone)
        return (await client.select(
            table: "app_usage_daily",
            query: "select=usage_date,seconds&child_id=eq.\(childId)&usage_date=gte.\(fromText)"
        )).map { rows -> [DayTotal] in
            var sums: [String: Int] = [:]
            for any in rows {
                guard let row = any as? [String: Any],
                      let dateText = row["usage_date"] as? String,
                      let seconds = row["seconds"] as? Int else { continue }
                sums[dateText, default: 0] += seconds
            }
            return (0..<days).map { offset in
                let date = calendar.date(byAdding: .day, value: offset, to: from) ?? from
                let text = isoDate(date, zone: zone)
                return DayTotal(date: date, seconds: sums[text] ?? 0)
            }
        }
    }
}

private func isoDate(_ date: Date, zone: TimeZone) -> String {
    let formatter = DateFormatter()
    formatter.calendar = Calendar(identifier: .gregorian)
    formatter.timeZone = zone
    formatter.dateFormat = "yyyy-MM-dd"
    return formatter.string(from: date)
}
