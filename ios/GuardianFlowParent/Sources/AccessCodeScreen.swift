import SwiftUI
import Foundation
import GFCore

/// Makes a short-lived code that unlocks the child's phone for a set time without changing any
/// saved controls — for a one-off ask like "let me finish this video". Mirrors Android's
/// `AccessCodeScreen` in FamilyScreens.kt.
struct AccessCodeScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var minutes = 30
    @State private var code: AccessCode?
    @State private var error: String?
    @State private var left = 0
    @State private var busy = false
    @State private var timer: Timer?

    var body: some View {
        Form {
            Section {
                Text("Use this code to unlock \(child.name)'s phone for a short time.")
                    .font(.headline)
                Text("\(child.name) types it on the \"Time is up\" screen. It works once and expires in 30 minutes. Anyone who has the code can give the phone extra time, so only share it with \(child.name) when you decide. The phone needs internet to check it.")
                    .font(.footnote).foregroundStyle(.secondary)
            }

            Section("Unlock for") {
                Picker("Unlock for", selection: $minutes) {
                    Text("15 min").tag(15)
                    Text("30 min").tag(30)
                    Text("1 hr").tag(60)
                }.pickerStyle(.segmented).labelsHidden()
            }

            if let code {
                Section {
                    Text(chunked(code.code))
                        .font(.system(size: 34, weight: .bold, design: .monospaced))
                    Text("Expires in \(left / 60):\(String(format: "%02d", left % 60)) · unlocks for \(code.minutes) minutes")
                        .foregroundStyle(.secondary)
                }
                Text("Making a new code cancels this one.").font(.caption).foregroundStyle(.secondary)
            } else {
                Section {
                    Button(busy ? "Please wait…" : "Make a code") { makeCode() }.disabled(busy)
                }
            }

            if let error { Section { Text(error).foregroundStyle(.red) } }
        }
        .navigationTitle("Parent access code")
        .onDisappear { timer?.invalidate() }
    }

    private func chunked(_ s: String) -> String {
        var out: [String] = []
        var rest = Substring(s)
        while !rest.isEmpty {
            out.append(String(rest.prefix(3)))
            rest = rest.dropFirst(min(3, rest.count))
        }
        return out.joined(separator: " ")
    }

    private func makeCode() {
        busy = true; error = nil
        Task {
            let result = await family.createAccessCode(childId: child.id, minutes: minutes)
            busy = false
            switch result {
            case .ok(let newCode):
                code = newCode
                startCountdown(until: newCode.expires)
            case .err(_, let message, _):
                error = message
            }
        }
    }

    private func startCountdown(until expires: Date) {
        timer?.invalidate()
        tick(expires)
        timer = Timer.scheduledTimer(withTimeInterval: 1, repeats: true) { _ in tick(expires) }
    }

    private func tick(_ expires: Date) {
        let remaining = Int(expires.timeIntervalSinceNow.rounded(.down))
        left = max(0, remaining)
        if remaining <= 0 { timer?.invalidate(); code = nil }
    }
}
