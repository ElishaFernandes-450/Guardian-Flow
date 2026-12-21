import Foundation

/// Someone who can always be called, even when the phone is locked. Mirrors one entry of
/// Android's `Controls.emergency` list.
public struct EmergencyContact: Equatable {
    public let name: String
    public let number: String
    public init(name: String, number: String) { self.name = name; self.number = number }
}

/// A child's saved controls (the `child_controls` table). A full mirror of Android's `Controls`
/// data class: lock/bonus, the weekly daily-limit schedule, downtime and school hours, the web
/// filter level, and emergency contacts.
public struct ChildControls: Equatable {
    public let lockedAt: Date?
    public let lockMode: String
    public let bonusUntil: Date?
    public let dailyEnabled: Bool
    /// Minutes allowed each day of the week, Monday first (matches Android's `weekly`).
    public let weekly: [Int]
    public let todayMinutes: Int?
    public let todayDate: String?
    public let downtimeEnabled: Bool
    public let downtimeStart: String
    public let downtimeEnd: String
    public let schoolEnabled: Bool
    public let schoolStart: String
    public let schoolEnd: String
    public let webFilter: String
    public let safesearch: String
    public let emergency: [EmergencyContact]
    public let monitorCalls: Bool
    public let monitorMessages: Bool
    public let callsIncoming: Bool
    public let callsOutgoing: Bool
    public let recordCalls: Bool
    public let smartAlerts: Bool

    public init(
        lockedAt: Date?, lockMode: String = "emergency_only", bonusUntil: Date?,
        dailyEnabled: Bool = false, weekly: [Int] = Array(repeating: 120, count: 7),
        todayMinutes: Int? = nil, todayDate: String? = nil,
        downtimeEnabled: Bool = false, downtimeStart: String = "21:00", downtimeEnd: String = "07:00",
        schoolEnabled: Bool = false, schoolStart: String = "08:00", schoolEnd: String = "15:00",
        webFilter: String = "explicit", safesearch: String = "filter",
        emergency: [EmergencyContact] = [],
        monitorCalls: Bool = false, monitorMessages: Bool = false,
        callsIncoming: Bool = true, callsOutgoing: Bool = true,
        recordCalls: Bool = false, smartAlerts: Bool = false
    ) {
        self.lockedAt = lockedAt; self.lockMode = lockMode; self.bonusUntil = bonusUntil
        self.dailyEnabled = dailyEnabled; self.weekly = weekly
        self.todayMinutes = todayMinutes; self.todayDate = todayDate
        self.downtimeEnabled = downtimeEnabled; self.downtimeStart = downtimeStart; self.downtimeEnd = downtimeEnd
        self.schoolEnabled = schoolEnabled; self.schoolStart = schoolStart; self.schoolEnd = schoolEnd
        self.webFilter = webFilter; self.safesearch = safesearch
        self.emergency = emergency
        self.monitorCalls = monitorCalls; self.monitorMessages = monitorMessages
        self.callsIncoming = callsIncoming; self.callsOutgoing = callsOutgoing
        self.recordCalls = recordCalls; self.smartAlerts = smartAlerts
    }

    public var isLocked: Bool { lockedAt != nil }
    public func isBonusActive(now: Date = Date()) -> Bool { (bonusUntil ?? .distantPast) > now }

    /// Minutes allowed today, in the family's own timezone (not necessarily this phone's): a
    /// one-day override wins over the weekly schedule.
    public func todayLimit(zone: TimeZone = FamilyZone.current, now: Date = Date()) -> Int {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = zone
        let today = calendar.startOfDay(for: now)
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.timeZone = zone
        formatter.dateFormat = "yyyy-MM-dd"
        let todayText = formatter.string(from: today)
        if let todayMinutes, todayDate == todayText { return todayMinutes }
        // Calendar's weekday is 1 = Sunday ... 7 = Saturday; `weekly` is Monday-first like
        // Android's (dayOfWeek.value - 1, where Monday = 1), so convert.
        let weekday = calendar.component(.weekday, from: today)
        let mondayFirstIndex = (weekday + 5) % 7
        guard weekly.indices.contains(mondayFirstIndex) else { return 120 }
        return weekly[mondayFirstIndex]
    }
}

public extension ParentFamily {
    /// Reads the child's saved controls. `nil` means the row doesn't exist yet (a brand-new
    /// child whose controls haven't been touched) - treat that the same as "nothing is on".
    func controls(childId: String) async -> ApiResult<ChildControls?> {
        (await client.select(table: "child_controls", query: "select=*&child_id=eq.\(childId)"))
            .map { rows -> ChildControls? in
                guard let row = rows.first as? [String: Any] else { return nil }
                return parseChildControls(row)
            }
    }

    /// Changes any part of the child's saved controls at once. Mirrors Android's
    /// `updateControls`, the general-purpose setter every screen uses under the hood.
    func updateControls(childId: String, patch: [String: Any]) async -> ApiResult<Void> {
        await client.update(table: "child_controls", filter: "child_id=eq.\(childId)", body: patch)
    }

    /// Locks or unlocks the phone right now (the Kids app enforces this once it polls for it -
    /// not ported to iOS yet; this just saves the parent's intent).
    func setLocked(childId: String, on: Bool) async -> ApiResult<Void> {
        await updateControls(childId: childId, patch: ["locked_at": on ? isoNow() : NSNull()])
    }

    /// Giving bonus time also unlocks a manually locked phone, same as Family Link. `minutes:
    /// nil` cancels any bonus time already running.
    func setBonus(childId: String, minutes: Int?) async -> ApiResult<Void> {
        var body: [String: Any] = ["bonus_until": minutes.map { isoFromNow(seconds: $0 * 60) } ?? NSNull()]
        if minutes != nil { body["locked_at"] = NSNull() }
        return await updateControls(childId: childId, patch: body)
    }

    /// Replaces the whole weekly daily-limit schedule, Monday first (7 values, minutes per day).
    func setWeeklyLimits(childId: String, weekly: [Int], enabled: Bool) async -> ApiResult<Void> {
        let keys = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"]
        var obj: [String: Any] = [:]
        for (key, minutes) in zip(keys, weekly) { obj[key] = minutes }
        return await updateControls(childId: childId, patch: ["weekly_limits": obj, "daily_limit_enabled": enabled])
    }

    func setDowntime(childId: String, enabled: Bool, start: String, end: String) async -> ApiResult<Void> {
        await updateControls(childId: childId, patch: ["downtime_enabled": enabled, "downtime_start": start, "downtime_end": end])
    }

    func setSchoolHours(childId: String, enabled: Bool, start: String, end: String) async -> ApiResult<Void> {
        await updateControls(childId: childId, patch: ["school_enabled": enabled, "school_start": start, "school_end": end])
    }

    func setWebFilter(childId: String, filter: String, safesearch: String) async -> ApiResult<Void> {
        await updateControls(childId: childId, patch: ["web_filter": filter, "safesearch": safesearch])
    }

    func setEmergencyContacts(childId: String, contacts: [EmergencyContact]) async -> ApiResult<Void> {
        let array = contacts.map { ["name": $0.name, "number": $0.number] }
        return await updateControls(childId: childId, patch: ["emergency_contacts": array])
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

private func parseChildControls(_ row: [String: Any]) -> ChildControls {
    let weeklyObj = row["weekly_limits"] as? [String: Any]
    let keys = ["mon", "tue", "wed", "thu", "fri", "sat", "sun"]
    let weekly = keys.map { (weeklyObj?[$0] as? Int) ?? 120 }
    let emergencyRows = (row["emergency_contacts"] as? [[String: Any]]) ?? []
    let emergency = emergencyRows.compactMap { contact -> EmergencyContact? in
        guard let number = contact["number"] as? String, !number.isEmpty else { return nil }
        return EmergencyContact(name: (contact["name"] as? String) ?? "", number: number)
    }
    return ChildControls(
        lockedAt: (row["locked_at"] as? String).flatMap(parseIso8601GF),
        lockMode: (row["lock_mode"] as? String) ?? "emergency_only",
        bonusUntil: (row["bonus_until"] as? String).flatMap(parseIso8601GF),
        dailyEnabled: (row["daily_limit_enabled"] as? Bool) ?? false,
        weekly: weekly,
        todayMinutes: row["today_limit_minutes"] as? Int,
        todayDate: row["today_limit_date"] as? String,
        downtimeEnabled: (row["downtime_enabled"] as? Bool) ?? false,
        downtimeStart: String(((row["downtime_start"] as? String) ?? "21:00").prefix(5)),
        downtimeEnd: String(((row["downtime_end"] as? String) ?? "07:00").prefix(5)),
        schoolEnabled: (row["school_enabled"] as? Bool) ?? false,
        schoolStart: String(((row["school_start"] as? String) ?? "08:00").prefix(5)),
        schoolEnd: String(((row["school_end"] as? String) ?? "15:00").prefix(5)),
        webFilter: (row["web_filter"] as? String) ?? "explicit",
        safesearch: (row["safesearch"] as? String) ?? "filter",
        emergency: emergency,
        monitorCalls: (row["monitor_calls_enabled"] as? Bool) ?? false,
        monitorMessages: (row["monitor_messages_enabled"] as? Bool) ?? false,
        callsIncoming: (row["calls_incoming_enabled"] as? Bool) ?? true,
        callsOutgoing: (row["calls_outgoing_enabled"] as? Bool) ?? true,
        recordCalls: (row["record_calls_enabled"] as? Bool) ?? false,
        smartAlerts: (row["smart_alerts_enabled"] as? Bool) ?? false
    )
}

private func isoNow() -> String { ISO8601DateFormatter().string(from: Date()) }
private func isoFromNow(seconds: Int) -> String { ISO8601DateFormatter().string(from: Date().addingTimeInterval(TimeInterval(seconds))) }
