import Foundation

/// Call/SMS metadata, Smart Alerts, the full message/browsing log, and call recordings - the iOS
/// parent-side mirror of Android's `CallSmsLog.kt` / `ContentMonitor.kt` reads. Capturing any of
/// this only ever happens on the Android Kids app (iOS sandboxing rules that out there); this file
/// is read/manage-only, matching how the actual household here is set up: parent on iPhone,
/// child's monitored phone on Android.

public struct CallLogRow: Identifiable, Equatable {
    public let number: String
    public let direction: String
    public let startedAt: Date?
    public let durationSec: Int?
    public var id: String { "\(number)-\(startedAt?.timeIntervalSince1970 ?? 0)" }
}

public struct SmsLogRow: Identifiable, Equatable {
    public let number: String
    public let direction: String
    public let sentAt: Date?
    public var id: String { "\(number)-\(sentAt?.timeIntervalSince1970 ?? 0)" }
}

public struct MessageLogRow: Identifiable, Equatable {
    public let appName: String
    public let body: String
    public let occurredAt: Date?
    public var id: String { "\(appName)-\(body.hashValue)-\(occurredAt?.timeIntervalSince1970 ?? 0)" }
}

public struct NumberRule: Identifiable, Equatable {
    public let id: String
    public let number: String
    public let label: String?
    public let action: String
}

public struct ContentAlertRow: Identifiable, Equatable {
    public let id: String
    public let appName: String
    public let risk: String
    public let category: String
    public let snippet: String
    public let screenshotPath: String?
    public let createdAt: Date?
}

public struct CallRecordingRow: Identifiable, Equatable {
    public let id: String
    public let number: String?
    public let startedAt: Date?
    public let durationSec: Int?
    public let audioPath: String
    public let note: String?
}

private func str(_ row: [String: Any], _ key: String) -> String? {
    guard let v = row[key] as? String, !v.isEmpty else { return nil }
    return v
}

public extension ParentFamily {
    func callLog(childId: String, limit: Int = 100) async -> ApiResult<[CallLogRow]> {
        (await client.select(table: "call_log", query: "select=number,direction,started_at,duration_sec&child_id=eq.\(childId)&order=started_at.desc&limit=\(limit)"))
            .map { rows in
                rows.compactMap { any -> CallLogRow? in
                    guard let row = any as? [String: Any] else { return nil }
                    return CallLogRow(
                        number: (row["number"] as? String) ?? "", direction: (row["direction"] as? String) ?? "",
                        startedAt: str(row, "started_at").flatMap(parseIso8601GF), durationSec: row["duration_sec"] as? Int
                    )
                }
            }
    }

    func smsLog(childId: String, limit: Int = 100) async -> ApiResult<[SmsLogRow]> {
        (await client.select(table: "sms_log", query: "select=number,direction,sent_at&child_id=eq.\(childId)&order=sent_at.desc&limit=\(limit)"))
            .map { rows in
                rows.compactMap { any -> SmsLogRow? in
                    guard let row = any as? [String: Any] else { return nil }
                    return SmsLogRow(number: (row["number"] as? String) ?? "", direction: (row["direction"] as? String) ?? "", sentAt: str(row, "sent_at").flatMap(parseIso8601GF))
                }
            }
    }

    /// The full on-screen text log - every chat/social message and every site visited, not just flagged ones.
    func messageLog(childId: String, limit: Int = 150) async -> ApiResult<[MessageLogRow]> {
        (await client.select(table: "message_log", query: "select=app_name,body,occurred_at&child_id=eq.\(childId)&order=occurred_at.desc&limit=\(limit)"))
            .map { rows in
                rows.compactMap { any -> MessageLogRow? in
                    guard let row = any as? [String: Any] else { return nil }
                    return MessageLogRow(appName: (row["app_name"] as? String) ?? "", body: (row["body"] as? String) ?? "", occurredAt: str(row, "occurred_at").flatMap(parseIso8601GF))
                }
            }
    }

    func numberRules(childId: String) async -> ApiResult<[NumberRule]> {
        (await client.select(table: "call_number_rules", query: "select=id,number,label,action&child_id=eq.\(childId)&order=created_at.desc"))
            .map { rows in
                rows.compactMap { any -> NumberRule? in
                    guard let row = any as? [String: Any], let id = row["id"] as? String else { return nil }
                    return NumberRule(id: id, number: (row["number"] as? String) ?? "", label: str(row, "label"), action: (row["action"] as? String) ?? "block")
                }
            }
    }

    func addNumberRule(familyId: String, childId: String, number: String, label: String?, action: String) async -> ApiResult<[Any]> {
        var row: [String: Any] = ["family_id": familyId, "child_id": childId, "number": number.trimmingCharacters(in: .whitespaces), "action": action]
        row["label"] = (label?.trimmingCharacters(in: .whitespaces)).flatMap { $0.isEmpty ? nil : $0 } ?? NSNull()
        return await client.insert(table: "call_number_rules", row: row)
    }

    func removeNumberRule(id: String) async -> ApiResult<Void> {
        await client.delete(table: "call_number_rules", filter: "id=eq.\(id)")
    }

    func contentAlerts(childId: String, limit: Int = 100) async -> ApiResult<[ContentAlertRow]> {
        (await client.select(table: "content_alerts", query: "select=id,app_name,risk,category,snippet,screenshot_path,created_at&child_id=eq.\(childId)&order=created_at.desc&limit=\(limit)"))
            .map { rows in
                rows.compactMap { any -> ContentAlertRow? in
                    guard let row = any as? [String: Any], let id = row["id"] as? String else { return nil }
                    return ContentAlertRow(
                        id: id, appName: (row["app_name"] as? String) ?? "", risk: (row["risk"] as? String) ?? "low",
                        category: (row["category"] as? String) ?? "", snippet: (row["snippet"] as? String) ?? "",
                        screenshotPath: str(row, "screenshot_path"), createdAt: str(row, "created_at").flatMap(parseIso8601GF)
                    )
                }
            }
    }

    func alertScreenshot(path: String) async -> ApiResult<Data> {
        await client.downloadObject(bucket: "content-alerts", path: path)
    }

    func callRecordings(childId: String, limit: Int = 100) async -> ApiResult<[CallRecordingRow]> {
        (await client.select(table: "call_recordings", query: "select=id,number,started_at,duration_sec,audio_path,note&child_id=eq.\(childId)&order=started_at.desc&limit=\(limit)"))
            .map { rows in
                rows.compactMap { any -> CallRecordingRow? in
                    guard let row = any as? [String: Any], let id = row["id"] as? String, let audioPath = row["audio_path"] as? String else { return nil }
                    return CallRecordingRow(
                        id: id, number: str(row, "number"), startedAt: str(row, "started_at").flatMap(parseIso8601GF),
                        durationSec: row["duration_sec"] as? Int, audioPath: audioPath, note: str(row, "note")
                    )
                }
            }
    }

    func recordingAudio(path: String) async -> ApiResult<Data> {
        await client.downloadObject(bucket: "call-recordings", path: path)
    }
}
