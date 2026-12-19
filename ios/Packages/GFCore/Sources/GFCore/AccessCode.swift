import Foundation

/// A short-lived code that gives the child a few extra unsupervised minutes without changing any
/// saved controls (mirrors Android's "give a quick code" flow, used for a one-off ask like "let me
/// finish this video"). Mirrors Android's `AccessCode`.
public struct AccessCode: Equatable {
    public let code: String
    public let expires: Date
    public let minutes: Int
}

private enum AccessCodeError: Error { case malformed }

public extension ParentFamily {
    func createAccessCode(childId: String, minutes: Int) async -> ApiResult<AccessCode> {
        await client.rpc("create_access_code", args: ["p_child_id": childId, "p_minutes": minutes])
            .map { any throws -> AccessCode in
                let row: [String: Any]?
                if let array = any as? [Any] { row = array.first as? [String: Any] } else { row = any as? [String: Any] }
                guard let row, let code = row["code"] as? String,
                      let expiresText = row["expires_at"] as? String,
                      let expires = parseIso8601GF(expiresText) else { throw AccessCodeError.malformed }
                return AccessCode(code: code, expires: expires, minutes: (row["minutes"] as? Int) ?? minutes)
            }
    }
}
