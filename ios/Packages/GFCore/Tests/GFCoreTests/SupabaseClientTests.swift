import XCTest
@testable import GFCore

/// A canned-response stand-in for the network, so these tests exercise SupabaseClient's real
/// logic (session saving, 401-triggers-refresh-then-retry, error mapping) without making an
/// actual HTTP call.
private actor StubTransport: HTTPTransport {
    struct Call { let request: URLRequest }

    /// One scripted response per call, in order. If calls outrun the script, the last entry repeats.
    private let script: [(status: Int, body: String)]
    private(set) var calls: [Call] = []
    private var index = 0

    init(_ script: [(status: Int, body: String)]) { self.script = script }

    func send(_ request: URLRequest) async -> (status: Int, body: Data)? {
        calls.append(Call(request: request))
        let i = min(index, script.count - 1)
        index += 1
        let entry = script[i]
        return (entry.status, Data(entry.body.utf8))
    }
}

private let testConfig = SupabaseConfig(url: "https://example.supabase.co", anonKey: String(repeating: "a", count: 40))

final class SupabaseClientTests: XCTestCase {
    func testSignInSavesSessionOnSuccess() async {
        let transport = StubTransport([(200, #"{"access_token":"tok1","refresh_token":"ref1","user":{"id":"u1"}}"#)])
        let store = InMemorySessionStore()
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        let result = await client.signIn(email: "a@example.com", password: "secret12")

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(store.accessToken, "tok1")
        XCTAssertEqual(store.refreshToken, "ref1")
        XCTAssertEqual(store.userId, "u1")
    }

    func testSignInMapsBadCredentialsToFriendlyMessage() async {
        let transport = StubTransport([(400, #"{"error_code":"invalid_credentials","msg":"Invalid login credentials"}"#)])
        let store = InMemorySessionStore()
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        let result = await client.signIn(email: "a@example.com", password: "wrong")

        guard case .err(let code, let message, _) = result else { return XCTFail("expected error, got \(result)") }
        XCTAssertEqual(code, "invalid_credentials")
        XCTAssertEqual(message, "That email or password is not right.")
        XCTAssertNil(store.accessToken)
    }

    func testAuthedCallWithNoSessionFailsWithoutNetworkCall() async {
        let transport = StubTransport([(200, "[]")])
        let store = InMemorySessionStore() // no accessToken set
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        let result = await client.select(table: "children", query: "select=*")

        guard case .err(let code, _, let status) = result else { return XCTFail("expected error, got \(result)") }
        XCTAssertEqual(code, "session_ended")
        XCTAssertEqual(status, 401)
        let callCount = await transport.calls.count
        XCTAssertEqual(callCount, 0, "should not have made a network call with no access token")
    }

    func testExpiredTokenTriggersRefreshThenRetries() async {
        // 1st call: 401 (expired). 2nd call: refresh succeeds. 3rd call: the retried original request succeeds.
        let transport = StubTransport([
            (401, #"{"error_code":"invalid_token"}"#),
            (200, #"{"access_token":"tok2","refresh_token":"ref2","user":{"id":"u1"}}"#),
            (200, #"[{"id":"c1"}]"#),
        ])
        let store = InMemorySessionStore()
        store.accessToken = "expired"
        store.refreshToken = "ref1"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        let result = await client.select(table: "children", query: "select=*")

        guard case .ok(let rows) = result else { return XCTFail("expected success after refresh, got \(result)") }
        XCTAssertEqual(rows.count, 1)
        XCTAssertEqual(store.accessToken, "tok2")
        let callCount = await transport.calls.count
        XCTAssertEqual(callCount, 3)
    }

    func testRefreshFailureEndsSessionRatherThanLoopingForever() async {
        let transport = StubTransport([
            (401, #"{"error_code":"invalid_token"}"#),
            (400, #"{"error_code":"invalid_grant"}"#), // refresh itself rejected
        ])
        let store = InMemorySessionStore()
        store.accessToken = "expired"
        store.refreshToken = "also-bad"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        let result = await client.select(table: "children", query: "select=*")

        guard case .err(let code, _, _) = result else { return XCTFail("expected error, got \(result)") }
        XCTAssertEqual(code, "session_ended")
        XCTAssertNil(store.accessToken, "a rejected refresh should clear the stored session")
        let callCount = await transport.calls.count
        XCTAssertEqual(callCount, 2, "should not retry a third time after the refresh itself failed")
    }

    func testNotConfiguredFailsWithoutAnyNetworkCall() async {
        let transport = StubTransport([(200, "{}")])
        let unconfigured = SupabaseConfig(url: "https://YOUR-PROJECT.supabase.co", anonKey: "YOUR-ANON-KEY")
        let store = InMemorySessionStore()
        store.accessToken = "whatever"
        let client = SupabaseClient(cfg: unconfigured, store: store, transport: transport)

        let result = await client.select(table: "children", query: "select=*")

        guard case .err(let code, _, _) = result else { return XCTFail("expected error, got \(result)") }
        XCTAssertEqual(code, "not_configured")
        let callCount = await transport.calls.count
        XCTAssertEqual(callCount, 0)
    }

    func testSignOutClearsLocalSessionEvenWithoutAccessToken() async {
        let transport = StubTransport([(200, "{}")])
        let store = InMemorySessionStore()
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        let result = await client.signOut(scope: "local")

        guard case .ok = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertNil(store.accessToken)
    }

    func testRequestSendsApiKeyAndBearerHeaders() async {
        let transport = StubTransport([(200, #"[{"id":"c1"}]"#)])
        let store = InMemorySessionStore()
        store.accessToken = "my-token"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)

        _ = await client.select(table: "children", query: "select=*")

        let calls = await transport.calls
        guard let req = calls.first?.request else { return XCTFail("expected a request") }
        XCTAssertEqual(req.value(forHTTPHeaderField: "apikey"), testConfig.anonKey)
        XCTAssertEqual(req.value(forHTTPHeaderField: "Authorization"), "Bearer my-token")
        XCTAssertEqual(req.url?.absoluteString, "https://example.supabase.co/rest/v1/children?select=*")
    }
}
