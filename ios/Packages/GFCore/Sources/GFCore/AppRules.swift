import Foundation

/// One app installed on a child's phone, as last reported by that phone. Mirrors Android's
/// `InstApp`.
public struct InstApp: Equatable, Identifiable {
    public let packageId: String
    public let name: String
    public let firstSeen: Date?
    public var id: String { packageId }
}

/// A saved rule for one app: block it, limit its daily minutes, or allow it without limit.
/// Mirrors Android's `AppRule`.
public struct AppRule: Equatable {
    public let packageId: String
    public let rule: String
    public let minutes: Int?
    public init(packageId: String, rule: String, minutes: Int?) {
        self.packageId = packageId; self.rule = rule; self.minutes = minutes
    }
}

public extension ParentFamily {
    /// Apps currently installed on the child's phone(s), one row per app, alphabetical.
    func installedApps(childId: String) async -> ApiResult<[InstApp]> {
        (await client.select(
            table: "installed_apps",
            query: "select=package_id,name,first_seen_at&child_id=eq.\(childId)&uninstalled_at=is.null&order=name.asc"
        )).map { rows -> [InstApp] in
            var seen = Set<String>()
            var result: [InstApp] = []
            for any in rows {
                guard let row = any as? [String: Any], let packageId = row["package_id"] as? String else { continue }
                guard !seen.contains(packageId) else { continue }
                seen.insert(packageId)
                let name = (row["name"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? packageId
                let firstSeen = (row["first_seen_at"] as? String).flatMap(parseIso8601GF)
                result.append(InstApp(packageId: packageId, name: name, firstSeen: firstSeen))
            }
            return result
        }
    }

    /// The rules already saved for this child, one row per app that has a rule.
    func appRules(childId: String) async -> ApiResult<[AppRule]> {
        (await client.select(
            table: "app_rules",
            query: "select=package_id,rule,daily_limit_minutes&child_id=eq.\(childId)"
        )).map { rows in
            rows.compactMap { any -> AppRule? in
                guard let row = any as? [String: Any],
                      let packageId = row["package_id"] as? String,
                      let rule = row["rule"] as? String else { return nil }
                return AppRule(packageId: packageId, rule: rule, minutes: row["daily_limit_minutes"] as? Int)
            }
        }
    }

    /// Sets, changes or removes the rule for one app. `rule` is "block", "limit" (with `minutes`),
    /// "allow" (unlimited), or `nil` to remove any existing rule. Mirrors Android's
    /// `setAppRule`: the old rule is always deleted first, then (unless `rule` is nil) the new
    /// one is inserted.
    func setAppRule(familyId: String, childId: String, app: InstApp, rule: String?, minutes: Int?) async -> ApiResult<Void> {
        let encodedPackageId = app.packageId.addingPercentEncoding(withAllowedCharacters: .urlQueryValueAllowed) ?? app.packageId
        let deleted = await client.delete(table: "app_rules", filter: "child_id=eq.\(childId)&package_id=eq.\(encodedPackageId)")
        if case .err = deleted { return deleted }
        guard let rule else { return .ok(()) }
        var row: [String: Any] = [
            "family_id": familyId, "child_id": childId, "package_id": app.packageId,
            "app_name": String(app.name.prefix(120)).isEmpty ? app.packageId : String(app.name.prefix(120)),
            "category": "other", "rule": rule,
        ]
        if rule == "limit" { row["daily_limit_minutes"] = minutes ?? 30 }
        return await client.insert(table: "app_rules", row: row).map { _ in () }
    }
}

private extension CharacterSet {
    /// Safe for a single query-string value: alphanumerics plus the handful of symbols that show
    /// up in Android package IDs (letters, digits, '.', '_').
    static let urlQueryValueAllowed: CharacterSet = {
        var set = CharacterSet.alphanumerics
        set.insert(charactersIn: ".-_~")
        return set
    }()
}
