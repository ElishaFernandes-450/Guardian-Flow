import Foundation

/// Where the backend lives. Both values are public by design (the "anon" key is protected by
/// the database's row-level security). They are filled in when the app is built.
/// There is NEVER a service-role / secret key in either app.
public struct SupabaseConfig {
    public let url: String
    public let anonKey: String

    public init(url: String, anonKey: String) {
        self.url = url
        self.anonKey = anonKey
    }

    public var baseUrl: String {
        var s = url.trimmingCharacters(in: .whitespacesAndNewlines)
        while s.hasSuffix("/") { s.removeLast() }
        return s
    }

    public var isConfigured: Bool {
        let key = anonKey.trimmingCharacters(in: .whitespacesAndNewlines)
        return baseUrl.hasPrefix("https://")
            && baseUrl.count > "https://x.y".count
            && !baseUrl.contains(" ")
            && key.count >= 20
            && !key.contains("YOUR-")
            && !baseUrl.contains("YOUR-")
    }

    /// Reads the two public values from the app's own Info.plist (filled in at build time by CI
    /// from the same GitHub repo variables the Android apps use — SUPABASE_URL / SUPABASE_ANON_KEY).
    public static func fromInfoPlist(bundle: Bundle = .main) -> SupabaseConfig {
        let url = (bundle.object(forInfoDictionaryKey: "GF_SUPABASE_URL") as? String) ?? ""
        let key = (bundle.object(forInfoDictionaryKey: "GF_SUPABASE_ANON_KEY") as? String) ?? ""
        return SupabaseConfig(url: url, anonKey: key)
    }
}
