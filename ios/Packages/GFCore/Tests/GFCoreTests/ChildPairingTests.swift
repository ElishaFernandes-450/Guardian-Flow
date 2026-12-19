import XCTest
@testable import GFCore

final class ChildPairingTests: XCTestCase {
    func testRedeemSavesSessionAndReturnsPinOnSuccess() async {
        let transport = ScriptedTransport([
            (200, #"{"access_token":"anon1","refresh_token":"anonref1","user":{"id":"child1"}}"#), // signInAnonymously
            (200, #"{"ok":true,"device_id":"dev1","pin":"4821","expires_at":"2026-12-19T12:00:00Z","child_name":"Alex","family_name":"The Smiths"}"#), // redeem_pairing_code
        ])
        let store = InMemorySessionStore()
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.redeem(code: "23456789AB", deviceName: "Alex's iPhone", model: "iPhone15,3", osVersion: "17.5", appVersion: "0.1.0")

        guard case .ok(let redeemed) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(redeemed.deviceId, "dev1")
        XCTAssertEqual(redeemed.pin, "4821")
        XCTAssertEqual(redeemed.childName, "Alex")
        XCTAssertEqual(redeemed.familyName, "The Smiths")
        XCTAssertEqual(store.accessToken, "anon1", "should remain signed in (anonymously) after a successful redeem")
    }

    func testRedeemSignsOutOnBadCode() async {
        let transport = ScriptedTransport([
            (200, #"{"access_token":"anon1","refresh_token":"anonref1","user":{"id":"child1"}}"#), // signInAnonymously
            (200, #"{"ok":false,"error":"invalid_or_expired_code"}"#), // redeem_pairing_code
        ])
        let store = InMemorySessionStore()
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.redeem(code: "WRONGCODE1", deviceName: "x", model: "x", osVersion: "x", appVersion: "x")

        guard case .err(let code, let message, _) = result else { return XCTFail("expected error, got \(result)") }
        XCTAssertEqual(code, "invalid_or_expired_code")
        XCTAssertEqual(message, "That code is wrong or has expired. Ask your parent for a new one.")
        XCTAssertNil(store.accessToken, "a rejected code should not leave the phone signed in")
    }

    func testRedeemReusesTheSameInstallIdAcrossCalls() async {
        let transport = ScriptedTransport([
            (200, #"{"access_token":"a","refresh_token":"r","user":{"id":"c"}}"#),
            (200, #"{"ok":true,"device_id":"d","pin":"0000","expires_at":"2026-12-19T12:00:00Z"}"#),
        ])
        let installStore = InMemoryInstallIdStore()
        let client = SupabaseClient(cfg: testConfig, store: InMemorySessionStore(), transport: transport)
        let pairing = ChildPairing(client: client, installStore: installStore)

        _ = await pairing.redeem(code: "23456789AB", deviceName: "x", model: "x", osVersion: "x", appVersion: "x")

        XCTAssertNotNil(installStore.installId)
        let calls = await transport.calls
        guard let body = calls.last?.request.httpBody,
              let json = try? JSONSerialization.jsonObject(with: body) as? [String: Any] else {
            return XCTFail("expected a JSON body on the redeem call")
        }
        XCTAssertEqual(json["p_install_id"] as? String, installStore.installId)
        XCTAssertEqual(json["p_platform"] as? String, "ios")
    }

    func testPendingStateReadsWaitingWhenNotYetApproved() async {
        let transport = ScriptedTransport([
            (200, #"[{"id":"dev1","status":"pending","approved_at":null,"pending_expires_at":"2099-01-01T00:00:00Z"}]"#),
        ])
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.pendingState()

        XCTAssertEqual(result, .ok(.waiting))
    }

    func testPendingStateReadsApprovedOnceApprovedAtIsSet() async {
        let transport = ScriptedTransport([
            (200, #"[{"id":"dev1","status":"pending","approved_at":"2026-12-19T11:00:00Z","pending_expires_at":"2099-01-01T00:00:00Z"}]"#),
        ])
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.pendingState()

        XCTAssertEqual(result, .ok(.approved))
    }

    func testPendingStateReadsMissingWhenNoDeviceRowExists() async {
        let transport = ScriptedTransport([(200, "[]")])
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.pendingState()

        XCTAssertEqual(result, .ok(.missing))
    }

    func testPendingStateTreatsAnExpiredPendingRowAsMissing() async {
        let transport = ScriptedTransport([
            (200, #"[{"id":"dev1","status":"pending","approved_at":null,"pending_expires_at":"2000-01-01T00:00:00Z"}]"#),
        ])
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.pendingState()

        XCTAssertEqual(result, .ok(.missing))
    }

    func testConfirmReturnsLinkedDetailsOnSuccess() async {
        let transport = ScriptedTransport([
            (200, #"{"ok":true,"device_id":"d1","child_id":"c1","family_id":"f1","child_name":"Alex"}"#),
        ])
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        let result = await pairing.confirm()

        guard case .ok(let linked) = result else { return XCTFail("expected success, got \(result)") }
        XCTAssertEqual(linked.deviceId, "d1")
        XCTAssertEqual(linked.childId, "c1")
        XCTAssertEqual(linked.familyId, "f1")
        XCTAssertEqual(linked.childName, "Alex")
    }

    func testDeclineSignsOutLocallyEvenOnServerError() async {
        let transport = ScriptedTransport([(500, #"{"message":"server error"}"#)])
        let store = InMemorySessionStore()
        store.accessToken = "tok"
        let client = SupabaseClient(cfg: testConfig, store: store, transport: transport)
        let pairing = ChildPairing(client: client, installStore: InMemoryInstallIdStore())

        _ = await pairing.decline()

        XCTAssertNil(store.accessToken, "declining should always sign this phone out locally")
    }
}
