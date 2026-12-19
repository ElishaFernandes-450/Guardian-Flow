import SwiftUI
import GFCore

/// "Forgot your phone's unlock code?" recovery setup: a TOTP secret the parent keeps in their own
/// authenticator app, used to prove it's really them if they ever need to recover a locked
/// child's phone without the normal PIN. Mirrors Android's recovery-setup screen.
struct RecoveryScreen: View {
    let client: SupabaseClient
    let familyId: String
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var status: RecoveryStatus?
    @State private var enrollment: RecoveryEnrollment?
    @State private var confirmCode = ""
    @State private var error: String?
    @State private var busy = false
    @State private var loading = false

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else if let enrollment {
                Section("Add this to your authenticator app") {
                    Text(enrollment.secret)
                        .font(.system(.body, design: .monospaced))
                        .textSelection(.enabled)
                    Text("This is shown only once. Add it to Google Authenticator, Authy, or a similar app now.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                Section("Then confirm") {
                    TextField("6-digit code from your app", text: $confirmCode)
                        .keyboardType(.numberPad)
                    Button(busy ? "Checking…" : "Confirm") { confirm() }
                        .disabled(busy || confirmCode.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            } else if let status, status.enrolled {
                Section {
                    Text("Recovery is set up.").foregroundStyle(.secondary)
                    Button(busy ? "Working…" : "Replace it") { enroll() }
                        .disabled(busy)
                }
            } else {
                Section {
                    Text("Not set up yet. Set this up so you can still unlock a child's phone if you ever forget the normal PIN.")
                        .foregroundStyle(.secondary)
                    Button(busy ? "Working…" : "Set up recovery") { enroll() }
                        .disabled(busy)
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("Phone-unlock recovery")
        .task { await load() }
    }

    private func load() async {
        loading = true
        let result = await family.recoveryStatus(familyId: familyId)
        loading = false
        switch result {
        case .ok(let value): status = value
        case .err(_, let message, _): error = message
        }
    }

    private func enroll() {
        busy = true
        Task {
            let result = await family.recoveryEnroll(familyId: familyId)
            busy = false
            switch result {
            case .ok(let value): enrollment = value
            case .err(_, let message, _): error = message
            }
        }
    }

    private func confirm() {
        busy = true
        Task {
            let result = await family.recoveryConfirm(familyId: familyId, code: confirmCode.trimmingCharacters(in: .whitespaces))
            busy = false
            switch result {
            case .ok(let ok):
                if ok {
                    enrollment = nil
                    confirmCode = ""
                    await load()
                } else {
                    error = "That code didn't match. Check your authenticator app and try again."
                }
            case .err(_, let message, _): error = message
            }
        }
    }
}
