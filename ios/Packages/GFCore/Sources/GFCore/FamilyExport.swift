import Foundation

/// Makes one JSON file with the family's information so the parent can keep a copy. It leaves
/// out secrets (pairing codes, keys). Device pairing details are not included. Mirrors Android's
/// `FamilyExport.build` field for field and table for table, so the same file comes out of either app.
public enum FamilyExport {
    private static func dateString(_ date: Date, zone: TimeZone) -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyy-MM-dd"
        f.timeZone = zone
        return f.string(from: date)
    }

    private static func jsonValue(_ s: String?) -> Any { (s as Any?) ?? NSNull() }

    private static func table(_ client: SupabaseClient, _ name: String, _ query: String) async -> Any {
        switch await client.select(table: name, query: query) {
        case .ok(let rows): return rows
        case .err(_, let message, _): return ["error": message]
        }
    }

    public static func build(client: SupabaseClient, me: Me?) async -> String {
        let zone = FamilyZone.current
        let today = Date()
        let since = dateString(Calendar.current.date(byAdding: .day, value: -90, to: today) ?? today, zone: zone)

        var root: [String: Any] = [:]
        root["exported_on"] = dateString(today, zone: zone)
        root["about"] = "A copy of your Guardian Flow family information. Keep it private."
        root["account"] = [
            "email": jsonValue(me?.email),
            "family": jsonValue(me?.familyName),
            "role": jsonValue(me?.role),
        ]
        root["children"] = await table(client, "children", "select=id,name,birth_date,daily_limit_minutes,location_sharing_enabled,created_at&order=created_at.asc")
        root["devices"] = await table(client, "devices", "select=id,child_id,name,platform,model,os_version,app_version,status,battery_level,last_seen_at,linked_at,revoked_at&order=created_at.asc")
        root["rules_and_schedules"] = await table(client, "child_controls", "select=*")
        root["app_rules"] = await table(client, "app_rules", "select=child_id,package_id,app_name,rule,daily_limit_minutes,created_at")
        root["installed_apps"] = await table(client, "installed_apps", "select=child_id,package_id,name,first_seen_at,last_seen_at,uninstalled_at&limit=2000")
        root["daily_app_usage_last_90_days"] = await table(client, "app_usage_daily", "select=child_id,usage_date,app_name,seconds&usage_date=gte.\(since)&order=usage_date.desc&limit=5000")
        root["locations_last_7_days"] = await table(client, "locations", "select=child_id,lat,lng,accuracy_m,recorded_at&order=recorded_at.desc&limit=2000")
        root["notifications"] = await table(client, "notifications", "select=type,title,body,created_at&order=created_at.desc&limit=200")

        guard let data = try? JSONSerialization.data(withJSONObject: root, options: [.prettyPrinted, .sortedKeys]),
              let text = String(data: data, encoding: .utf8) else {
            return "{\"error\":\"Could not build the export.\"}"
        }
        return text
    }
}
