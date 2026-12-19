import Foundation

/// A two-step login method (an authenticator app).
public struct MfaFactor: Equatable {
    public let id: String
    public let type: String
    public let status: String
    public let name: String
}

/// What the person types into their authenticator app to finish setup.
public struct MfaEnrollment: Equatable {
    public let factorId: String
    public let secret: String
    public let uri: String
}

/// Result of creating an account.
public enum SignUpOutcome: Equatable {
    case signedIn
    case needsEmailConfirmation
}

/// Sends one HTTP request and returns its status code and body, or nil on a network failure
/// (no connection, timeout, etc. — anything that never got a response from the server at all).
/// A protocol, not a hardcoded URLSession call, purely so tests can swap in a stub that returns
/// canned responses instead of making a real network call.
public protocol HTTPTransport {
    func send(_ request: URLRequest) async -> (status: Int, body: Data)?
}

/// The real transport, used by the apps. Not covered by unit tests itself (there is nothing to
/// assert beyond "it calls URLSession"); `SupabaseClientTests` cover the logic built on top of it
/// using a stub transport instead.
public struct URLSessionTransport: HTTPTransport {
    public init() {}
    public func send(_ request: URLRequest) async -> (status: Int, body: Data)? {
        do {
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else { return nil }
            return (http.statusCode, data)
        } catch {
            return nil
        }
    }
}

/// Small, dependency-free client for Supabase Auth (GoTrue) and the database API (PostgREST).
/// Everything goes over HTTPS with the public "anon" key plus the signed-in person's own token;
/// the database's row-level security decides what each person may see or change. Mirrors
/// Android's `SupabaseClient.kt` method for method, so the same server behaves the same way
/// from either app.
public actor SupabaseClient {
    private let cfg: SupabaseConfig
    private let store: SessionStore
    private let transport: HTTPTransport

    public init(cfg: SupabaseConfig, store: SessionStore, transport: HTTPTransport = URLSessionTransport()) {
        self.cfg = cfg
        self.store = store
        self.transport = transport
    }

    public var isConfigured: Bool { cfg.isConfigured }
    public var hasSession: Bool { store.accessToken != nil && store.refreshToken != nil }
    public var userId: String? { store.userId }

    public func signOutLocal() { store.clear() }

    /// Ends the login on the server, not only on this phone. `scope`: "local" = this phone,
    /// "global" = every phone, "others" = every phone except this one. For "local" this phone
    /// always forgets its login, even if the server could not be reached.
    @discardableResult
    public func signOut(scope: String = "local") async -> ApiResult<Void> {
        let hadToken = store.accessToken != nil && cfg.isConfigured
        let r: Raw? = hadToken ? await raw(method: "POST", path: "/auth/v1/logout?scope=\(scope)", body: "{}", useSession: true) : nil
        let ok = r == nil || (isHttp(r) && (okStatus(r) || statusIs(r, 401)))
        if scope == "local" || (scope == "global" && ok) { store.clear() }
        if ok { return .ok(()) }
        if case .http(let status, let text) = r! { return httpErr(status, text) }
        return .err(code: "network", message: ErrorText.friendly(code: "network", rawMessage: nil, httpStatus: 0))
    }

    // MARK: - Auth

    public func signUp(email: String, password: String) async -> ApiResult<SignUpOutcome> {
        let body = jsonString(["email": email.trimmingCharacters(in: .whitespaces), "password": password])
        let r = await raw(method: "POST", path: "/auth/v1/signup", body: body, useSession: false)
        switch r {
        case .fail: return httpFailErr()
        case .http(let status, let text):
            guard (200...299).contains(status) else { return httpErr(status, text) }
            if let j = parseObject(text), j["access_token"] != nil {
                saveSession(j)
                return .ok(.signedIn)
            }
            return .ok(.needsEmailConfirmation)
        }
    }

    public func signIn(email: String, password: String) async -> ApiResult<Void> {
        let body = jsonString(["email": email.trimmingCharacters(in: .whitespaces), "password": password])
        return await sessionCall(path: "/auth/v1/token?grant_type=password", body: body)
    }

    // MARK: - Password reset and two-step login

    /// Asks the server to email a reset code. The server answers the same way whether or not the
    /// email has an account.
    public func recoverPassword(email: String) async -> ApiResult<Void> {
        let body = jsonString(["email": email.trimmingCharacters(in: .whitespaces)])
        let r = await raw(method: "POST", path: "/auth/v1/recover", body: body, useSession: false)
        switch r {
        case .fail: return httpFailErr()
        case .http(let status, let text): return (200...299).contains(status) ? .ok(()) : httpErr(status, text)
        }
    }

    /// Checks the emailed code. If it is right, this phone is signed in so a new password can be set.
    public func verifyRecoveryCode(email: String, code: String) async -> ApiResult<Void> {
        let body = jsonString(["type": "recovery", "email": email.trimmingCharacters(in: .whitespaces), "token": code.trimmingCharacters(in: .whitespaces)])
        return await sessionCall(path: "/auth/v1/verify", body: body)
    }

    public func updatePassword(_ newPassword: String) async -> ApiResult<Void> {
        await authed(method: "PUT", path: "/auth/v1/user", body: jsonString(["password": newPassword])) { _ in () }
    }

    public func mfaFactors() async -> ApiResult<[MfaFactor]> {
        await authed(method: "GET", path: "/auth/v1/user", body: nil) { text in
            guard let j = parseObject(text), let arr = j["factors"] as? [[String: Any]] else { return [] }
            return arr.map {
                MfaFactor(id: $0["id"] as? String ?? "",
                          type: $0["factor_type"] as? String ?? "",
                          status: $0["status"] as? String ?? "",
                          name: $0["friendly_name"] as? String ?? "")
            }
        }
    }

    public func mfaEnroll(friendlyName: String) async -> ApiResult<MfaEnrollment> {
        let body = jsonString(["factor_type": "totp", "friendly_name": friendlyName, "issuer": "Guardian Flow"])
        return await authed(method: "POST", path: "/auth/v1/factors", body: body) { text in
            guard let j = parseObject(text),
                  let id = j["id"] as? String,
                  let totp = j["totp"] as? [String: Any],
                  let secret = totp["secret"] as? String,
                  let uri = totp["uri"] as? String else {
                throw ParseError.malformed
            }
            return MfaEnrollment(factorId: id, secret: secret, uri: uri)
        }
    }

    /// Checks a 6-digit code. If it is right, this phone's login is upgraded to the stronger
    /// two-step level.
    public func mfaVerify(factorId: String, code: String) async -> ApiResult<Void> {
        let ch = await authed(method: "POST", path: "/auth/v1/factors/\(factorId)/challenge", body: "{}") { text -> String in
            guard let j = parseObject(text), let id = j["id"] as? String else { throw ParseError.malformed }
            return id
        }
        guard case .ok(let challengeId) = ch else {
            if case .err(let code, let message, let status) = ch { return .err(code: code, message: message, httpStatus: status) }
            return .err(code: "bad_response", message: ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 0))
        }
        let body = jsonString(["challenge_id": challengeId, "code": code.trimmingCharacters(in: .whitespaces)])
        return await authed(method: "POST", path: "/auth/v1/factors/\(factorId)/verify", body: body) { text in
            guard let j = parseObject(text) else { throw ParseError.malformed }
            self.saveSession(j)
        }
    }

    public func mfaUnenroll(factorId: String) async -> ApiResult<Void> {
        await authed(method: "DELETE", path: "/auth/v1/factors/\(factorId)", body: nil) { _ in () }
    }

    /// A child phone signs in without an email. The database only lets such a session redeem a
    /// pairing code.
    public func signInAnonymously() async -> ApiResult<Void> {
        await sessionCall(path: "/auth/v1/signup", body: "{}")
    }

    private func sessionCall(path: String, body: String) async -> ApiResult<Void> {
        let r = await raw(method: "POST", path: path, body: body, useSession: false)
        switch r {
        case .fail: return httpFailErr()
        case .http(let status, let text):
            if (200...299).contains(status), let j = parseObject(text), j["access_token"] != nil {
                saveSession(j)
                return .ok(())
            }
            return httpErr(status, text)
        }
    }

    private func saveSession(_ j: [String: Any]) {
        store.accessToken = (j["access_token"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        store.refreshToken = (j["refresh_token"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        if let user = j["user"] as? [String: Any] {
            store.userId = (user["id"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        }
    }

    private func refresh() async -> Bool {
        guard let rt = store.refreshToken else { return false }
        let r = await raw(method: "POST", path: "/auth/v1/token?grant_type=refresh_token", body: jsonString(["refresh_token": rt]), useSession: false)
        if case .http(let status, let text) = r, (200...299).contains(status), let j = parseObject(text), j["access_token"] != nil {
            saveSession(j)
            return true
        }
        if case .http(let status, _) = r, status == 400 || status == 401 || status == 403 {
            store.clear()
        }
        return false
    }

    // MARK: - Database

    /// Calls a database function. Returns the parsed JSON value (dictionary, array, string,
    /// number, bool) or nil.
    public func rpc(_ name: String, args: [String: Any] = [:]) async -> ApiResult<Any?> {
        await authed(method: "POST", path: "/rest/v1/rpc/\(name)", body: jsonString(args)) { text in parseAny(text) }
    }

    public func select(table: String, query: String) async -> ApiResult<[Any]> {
        await authed(method: "GET", path: "/rest/v1/\(table)?\(query)", body: nil) { text in
            guard let arr = try? JSONSerialization.jsonObject(with: Data((text.isEmpty ? "[]" : text).utf8)) as? [Any] else { throw ParseError.malformed }
            return arr
        }
    }

    public func insert(table: String, row: [String: Any]) async -> ApiResult<[Any]> {
        await authed(method: "POST", path: "/rest/v1/\(table)", body: jsonString(row), prefer: "return=representation") { text in
            guard let arr = try? JSONSerialization.jsonObject(with: Data((text.isEmpty ? "[]" : text).utf8)) as? [Any] else { throw ParseError.malformed }
            return arr
        }
    }

    public func upsert(table: String, rows: [[String: Any]], onConflict: String) async -> ApiResult<Void> {
        await authed(method: "POST", path: "/rest/v1/\(table)?on_conflict=\(onConflict)", body: jsonArrayString(rows), prefer: "resolution=merge-duplicates,return=minimal") { _ in () }
    }

    /// Changes rows that match `filter` (for example "id=eq.123"). The database's rules decide if
    /// it is allowed.
    public func update(table: String, filter: String, body: [String: Any]) async -> ApiResult<Void> {
        await authed(method: "PATCH", path: "/rest/v1/\(table)?\(filter)", body: jsonString(body), prefer: "return=minimal") { _ in () }
    }

    /// Removes rows that match `filter`. The database's rules decide if it is allowed.
    public func delete(table: String, filter: String) async -> ApiResult<Void> {
        await authed(method: "DELETE", path: "/rest/v1/\(table)?\(filter)", body: nil, prefer: "return=minimal") { _ in () }
    }

    // MARK: - Storage

    /// Downloads a small file (for example, the latest live-screen frame). `fresh: true` adds a
    /// cache-busting query parameter, since a live-screen poll must never see a cached copy of
    /// the previous frame.
    public func downloadObject(bucket: String, path: String, fresh: Bool = false) async -> ApiResult<Data> {
        guard cfg.isConfigured else { return notConfigured() }
        guard store.accessToken != nil else {
            return .err(code: "session_ended", message: ErrorText.friendly(code: "session_ended", rawMessage: nil, httpStatus: 401), httpStatus: 401)
        }
        var fullPath = "/storage/v1/object/authenticated/\(bucket)/\(path)"
        if fresh { fullPath += "?t=\(Int(Date().timeIntervalSince1970 * 1000))" }
        var r = await rawBinary(method: "GET", path: fullPath)
        if case .http(let status, let data) = r, status == 401 || (status == 400 && String(data: data, encoding: .utf8)?.contains("JWT") == true) {
            if await refresh() {
                r = await rawBinary(method: "GET", path: fullPath)
            } else {
                return .err(code: "session_ended", message: ErrorText.friendly(code: "session_ended", rawMessage: nil, httpStatus: 401), httpStatus: 401)
            }
        }
        switch r {
        case .fail: return httpFailErr()
        case .http(let status, let data):
            guard (200...299).contains(status) else { return httpErr(status, String(data: data, encoding: .utf8) ?? "") }
            return .ok(data)
        }
    }

    private enum ParseError: Error { case malformed }

    private func authed<T>(
        method: String, path: String, body: String?, prefer: String? = nil, parse: (String) throws -> T
    ) async -> ApiResult<T> {
        guard cfg.isConfigured else { return notConfigured() }
        guard store.accessToken != nil else {
            return .err(code: "session_ended", message: ErrorText.friendly(code: "session_ended", rawMessage: nil, httpStatus: 401), httpStatus: 401)
        }
        var r = await raw(method: method, path: path, body: body, useSession: true, prefer: prefer)
        if case .http(let status, let text) = r, status == 401 || (status == 400 && text.contains("JWT")) {
            if await refresh() {
                r = await raw(method: method, path: path, body: body, useSession: true, prefer: prefer)
            } else {
                return .err(code: "session_ended", message: ErrorText.friendly(code: "session_ended", rawMessage: nil, httpStatus: 401), httpStatus: 401)
            }
        }
        switch r {
        case .fail: return httpFailErr()
        case .http(let status, let text):
            guard (200...299).contains(status) else { return httpErr(status, text) }
            do { return .ok(try parse(text)) }
            catch { return .err(code: "bad_response", message: ErrorText.friendly(code: nil, rawMessage: nil, httpStatus: 0), httpStatus: status) }
        }
    }

    // MARK: - Plumbing

    private enum Raw {
        case http(status: Int, text: String)
        case fail
    }

    private enum RawBinary {
        case http(status: Int, data: Data)
        case fail
    }

    private func isHttp(_ r: Raw?) -> Bool { if case .http = r { return true } else { return false } }
    private func okStatus(_ r: Raw?) -> Bool { if case .http(let s, _) = r { return (200...299).contains(s) } else { return false } }
    private func statusIs(_ r: Raw?, _ code: Int) -> Bool { if case .http(let s, _) = r { return s == code } else { return false } }

    private func httpFailErr<T>() -> ApiResult<T> {
        .err(code: "network", message: ErrorText.friendly(code: "network", rawMessage: nil, httpStatus: 0))
    }

    private func httpErr<T>(_ status: Int, _ text: String) -> ApiResult<T> {
        let j = parseObject(text)
        let code = (j?["error_code"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (j?["code"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (j?["error"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let msg = (j?["msg"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (j?["message"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            ?? (j?["error_description"] as? String).flatMap { $0.isEmpty ? nil : $0 }
        let c = code ?? "http_\(status)"
        return .err(code: c, message: ErrorText.friendly(code: code, rawMessage: msg, httpStatus: status), httpStatus: status)
    }

    private func notConfigured<T>() -> ApiResult<T> {
        .err(code: "not_configured", message: ErrorText.friendly(code: "not_configured", rawMessage: nil, httpStatus: 0))
    }

    private func raw(method: String, path: String, body: String?, useSession: Bool, prefer: String? = nil) async -> Raw {
        guard cfg.isConfigured, let url = URL(string: cfg.baseUrl + path) else { return .fail }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 20
        req.setValue(cfg.anonKey, forHTTPHeaderField: "apikey")
        // A new-style publishable key (sb_publishable_...) is not a login token, so it goes in
        // "apikey" only.
        let bearer = (useSession ? store.accessToken : nil) ?? (cfg.anonKey.hasPrefix("eyJ") ? cfg.anonKey : nil)
        if let bearer { req.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization") }
        req.setValue("application/json", forHTTPHeaderField: "Accept")
        if let prefer { req.setValue(prefer, forHTTPHeaderField: "Prefer") }
        if let body {
            req.setValue("application/json", forHTTPHeaderField: "Content-Type")
            req.httpBody = Data(body.utf8)
        }
        guard let (status, data) = await transport.send(req) else { return .fail }
        return .http(status: status, text: String(data: data, encoding: .utf8) ?? "")
    }

    private func rawBinary(method: String, path: String) async -> RawBinary {
        guard cfg.isConfigured, let url = URL(string: cfg.baseUrl + path) else { return .fail }
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = 20
        req.setValue(cfg.anonKey, forHTTPHeaderField: "apikey")
        let bearer = store.accessToken ?? (cfg.anonKey.hasPrefix("eyJ") ? cfg.anonKey : nil)
        if let bearer { req.setValue("Bearer " + bearer, forHTTPHeaderField: "Authorization") }
        req.setValue("no-cache", forHTTPHeaderField: "cache-control")
        guard let (status, data) = await transport.send(req) else { return .fail }
        return .http(status: status, data: data)
    }
}

// MARK: - Minimal JSON helpers (no external dependency)

private func jsonString(_ dict: [String: Any]) -> String {
    (try? JSONSerialization.data(withJSONObject: dict)).flatMap { String(data: $0, encoding: .utf8) } ?? "{}"
}

private func jsonArrayString(_ arr: [[String: Any]]) -> String {
    (try? JSONSerialization.data(withJSONObject: arr)).flatMap { String(data: $0, encoding: .utf8) } ?? "[]"
}

private func parseObject(_ text: String) -> [String: Any]? {
    try? JSONSerialization.jsonObject(with: Data(text.utf8)) as? [String: Any]
}

private func parseAny(_ text: String) -> Any? {
    let t = text.trimmingCharacters(in: .whitespacesAndNewlines)
    if t.isEmpty || t == "null" { return nil }
    switch t.first {
    case "{":
        return try? JSONSerialization.jsonObject(with: Data(t.utf8)) as? [String: Any]
    case "[":
        return try? JSONSerialization.jsonObject(with: Data(t.utf8)) as? [Any]
    case "\"":
        // A bare JSON string isn't valid top-level JSON for JSONSerialization, so wrap it in an
        // array to decode it, then unwrap.
        if let arr = try? JSONSerialization.jsonObject(with: Data("[\(t)]".utf8)) as? [Any], let first = arr.first {
            return first
        }
        return t
    default:
        return t
    }
}
