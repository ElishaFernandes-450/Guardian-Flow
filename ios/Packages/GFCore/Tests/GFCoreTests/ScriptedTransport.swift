import Foundation
@testable import GFCore

/// A canned-response stand-in for the network, shared by every test file in this target, so
/// tests exercise real client logic (session saving, 401-triggers-refresh-then-retry, error
/// mapping, pairing) without making an actual HTTP call.
actor ScriptedTransport: HTTPTransport {
    struct Call { let request: URLRequest }

    /// One scripted response per call, in order. If calls outrun the script, the last entry repeats.
    private let script: [(status: Int, body: Data)]
    private(set) var calls: [Call] = []
    private var index = 0

    init(_ script: [(status: Int, body: String)]) { self.script = script.map { ($0.status, Data($0.body.utf8)) } }
    init(_ script: [(status: Int, body: Data)]) { self.script = script }

    func send(_ request: URLRequest) async -> (status: Int, body: Data)? {
        calls.append(Call(request: request))
        let i = min(index, script.count - 1)
        index += 1
        return script[i]
    }
}
