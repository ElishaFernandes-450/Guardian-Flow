import SwiftUI
import UIKit
import GFCore

/// Email/password account recovery: a 6-digit code to the person's email, then a new password.
/// Mirrors Android's `ForgotPasswordScreen`.
struct ForgotPasswordScreen: View {
    let client: SupabaseClient
    let startEmail: String
    let onSignedIn: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var email: String
    @State private var sent = false
    @State private var code = ""
    @State private var pass1 = ""
    @State private var pass2 = ""
    @State private var busy = false
    @State private var message: String?
    @State private var good = false

    init(client: SupabaseClient, startEmail: String, onSignedIn: @escaping () -> Void) {
        self.client = client
        self.startEmail = startEmail
        self.onSignedIn = onSignedIn
        _email = State(initialValue: startEmail)
    }

    var body: some View {
        Form {
            if !sent {
                Section {
                    Text("Type your email. We will send a 6-digit code to it.")
                        .foregroundStyle(.secondary)
                    TextField("Email", text: $email)
                        .keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                }
                Section {
                    Button(busy ? "Please wait…" : "Send me a code") {
                        guard !busy, email.contains("@") else { return }
                        busy = true; message = nil
                        Task {
                            switch await client.recoverPassword(email: email) {
                            case .ok:
                                sent = true; good = true
                                message = "If \(email.trimmingCharacters(in: .whitespaces)) has an account, a code is on its way. It can take a minute."
                            case .err(_, let m, _):
                                good = false; message = m
                            }
                            busy = false
                        }
                    }.disabled(busy || !email.contains("@"))
                }
            } else {
                Section {
                    Text("Type the 6-digit code from the email and choose a new password.")
                        .foregroundStyle(.secondary)
                    TextField("Code from the email", text: $code)
                        .keyboardType(.numberPad)
                    SecureField("New password (8 or more)", text: $pass1)
                    SecureField("New password again", text: $pass2)
                }
                Section {
                    Button(busy ? "Please wait…" : "Set new password") {
                        guard !busy else { return }
                        if code.count < 6 { good = false; message = "Type the code from the email." }
                        else if pass1.count < 8 { good = false; message = "Use at least 8 characters." }
                        else if pass1 != pass2 { good = false; message = "The two passwords do not match." }
                        else {
                            busy = true; message = nil
                            Task {
                                let v = await client.verifyRecoveryCode(email: email, code: code)
                                if case .err(_, let m, _) = v { good = false; message = m; busy = false; return }
                                let u = await client.updatePassword(pass1)
                                if case .err(_, let m, _) = u {
                                    good = false; message = m
                                    _ = await client.signOut(scope: "local")
                                    busy = false
                                    return
                                }
                                // A password was reset, so any other phone that was signed in is signed out.
                                _ = await client.signOut(scope: "others")
                                busy = false
                                onSignedIn()
                            }
                        }
                    }
                    Button("Send a new code") { sent = false; code = ""; message = nil }
                }
            }
            if let message {
                Section { Text(message).foregroundStyle(good ? .green : .red) }
            }
        }
        .navigationTitle("Forgot your password?")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Back to sign in") { dismiss() } }
        }
    }
}

/// The 6-digit check from an authenticator app, asked for right after a correct password when
/// two-step login is on. Mirrors Android's `MfaChallengeScreen`.
struct MfaChallengeScreen: View {
    let client: SupabaseClient
    let factor: MfaFactor
    let onDone: () -> Void
    let onCancel: () -> Void

    @State private var code = ""
    @State private var busy = false
    @State private var error: String?

    var body: some View {
        Form {
            Section {
                Text("Open your authenticator app and type the 6-digit code for Guardian Flow.")
                    .foregroundStyle(.secondary)
                TextField("6-digit code", text: $code)
                    .keyboardType(.numberPad)
                    .onChange(of: code) { _ in code = String(code.filter(\.isNumber).prefix(6)) }
            }
            Section {
                Button(busy ? "Please wait…" : "Continue") {
                    guard !busy, code.count == 6 else { return }
                    busy = true; error = nil
                    Task {
                        switch await client.mfaVerify(factorId: factor.id, code: code) {
                        case .ok: onDone()
                        case .err(_, let m, _): error = m; code = ""
                        }
                        busy = false
                    }
                }.disabled(busy || code.count != 6)
                if let error { Text(error).foregroundStyle(.red) }
                Button("Cancel and sign out", role: .destructive, action: onCancel)
            }
        }
        .navigationTitle("Two-step check")
        .navigationBarBackButtonHidden(true)
    }
}

/// Turning two-step login on or off. Mirrors Android's `TwoStepScreen`.
struct TwoStepScreen: View {
    let client: SupabaseClient
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var factor: MfaFactor?
    @State private var loaded = false
    @State private var error: String?
    @State private var enrollment: MfaEnrollment?
    @State private var code = ""
    @State private var busy = false
    @State private var confirmOn = false
    @State private var confirmOff = false

    var body: some View {
        Form {
            if let error { Section { Text(error).foregroundStyle(.red) } }
            if !loaded {
                Section { ProgressView() }
            } else if let en = enrollment {
                Section("Step 1. Add Guardian Flow to your authenticator app") {
                    Text("Open an authenticator app (like Google Authenticator), choose \"Enter a setup key\", and type this key:")
                        .foregroundStyle(.secondary)
                    Text(chunked(en.secret)).font(.title3.monospaced())
                    Button("Copy the key") { UIPasteboard.general.string = en.secret }
                    if let url = URL(string: en.uri) {
                        Button("Open in my authenticator app") { UIApplication.shared.open(url) }
                    }
                }
                Section("Step 2. Type the 6-digit code it shows") {
                    TextField("6-digit code", text: $code)
                        .keyboardType(.numberPad)
                        .onChange(of: code) { _ in code = String(code.filter(\.isNumber).prefix(6)) }
                    Button(busy ? "Please wait…" : "Turn on two-step login") {
                        guard !busy, code.count == 6 else { return }
                        busy = true; error = nil
                        Task {
                            switch await client.mfaVerify(factorId: en.factorId, code: code) {
                            case .ok: enrollment = nil; code = ""; await load()
                            case .err(_, let m, _): error = m; code = ""
                            }
                            busy = false
                        }
                    }.disabled(busy || code.count != 6)
                    Button("Cancel") { enrollment = nil; code = "" }
                }
            } else if let factor {
                Section {
                    Text("On").foregroundStyle(.green)
                    Text("You need a code from your authenticator app each time you sign in on a new phone or after signing out.")
                        .foregroundStyle(.secondary)
                }
                Section {
                    TextField("Current 6-digit code, to confirm it's you", text: $code)
                        .keyboardType(.numberPad)
                        .onChange(of: code) { _ in code = String(code.filter(\.isNumber).prefix(6)) }
                    Button("Turn off", role: .destructive) {
                        guard code.count == 6, !busy else { return }
                        busy = true; error = nil
                        Task {
                            let v = await client.mfaVerify(factorId: factor.id, code: code)
                            if case .err(_, let m, _) = v { error = m; busy = false; code = ""; return }
                            let d = await client.mfaUnenroll(factorId: factor.id)
                            if case .err(_, let m, _) = d { error = m } else { await load() }
                            busy = false; code = ""
                        }
                    }.disabled(busy || code.count != 6)
                }
            } else {
                Section {
                    Text("Off").foregroundStyle(.orange)
                    Text("Two-step login asks for a 6-digit code from an app on your phone every time you sign in. It protects your family if someone learns your password.")
                        .foregroundStyle(.secondary)
                }
                Section {
                    Button("Turn on") { confirmOn = true }
                }
            }
        }
        .navigationTitle("Two-step login")
        .task { await load() }
        .alert("Before you turn this on", isPresented: $confirmOn) {
            Button("Cancel", role: .cancel) {}
            Button("Continue") { Task { await startEnroll() } }
        } message: {
            Text("If you lose the phone with your authenticator app, you will not be able to sign in. There are no recovery codes yet. Keep the setup key somewhere safe, such as written on paper. Do you want to continue?")
        }
    }

    private func chunked(_ s: String) -> String {
        stride(from: 0, to: s.count, by: 4).map { i -> String in
            let start = s.index(s.startIndex, offsetBy: i)
            let end = s.index(start, offsetBy: 4, limitedBy: s.endIndex) ?? s.endIndex
            return String(s[start..<end])
        }.joined(separator: " ")
    }

    private func load() async {
        switch await family.verifiedFactor() {
        case .ok(let f): factor = f; error = nil
        case .err(_, let m, _): error = m
        }
        loaded = true
    }

    private func startEnroll() async {
        error = nil
        // Remove any half-finished setup from before, then start a fresh one with its own name.
        if case .ok(let factors) = await client.mfaFactors() {
            for f in factors where f.status != "verified" { _ = await client.mfaUnenroll(factorId: f.id) }
        }
        switch await client.mfaEnroll(friendlyName: "Guardian Flow \(Int(Date().timeIntervalSince1970))") {
        case .ok(let e): enrollment = e
        case .err(_, let m, _): error = m
        }
    }
}

/// Choosing a new account password while already signed in. Mirrors Android's `ChangePasswordDialog`.
struct ChangePasswordScreen: View {
    let client: SupabaseClient
    @Environment(\.dismiss) private var dismiss

    @State private var p1 = ""
    @State private var p2 = ""
    @State private var busy = false
    @State private var message: String?
    @State private var done = false

    var body: some View {
        Form {
            if !done {
                Section {
                    SecureField("New password (8 or more)", text: $p1)
                    SecureField("New password again", text: $p2)
                }
            }
            if let message { Section { Text(message).foregroundStyle(done ? .green : .red) } }
            Section {
                if done {
                    Button("OK") { dismiss() }
                } else {
                    Button(busy ? "Please wait…" : "Save") {
                        guard !busy else { return }
                        if p1.count < 8 { message = "Use at least 8 characters." }
                        else if p1 != p2 { message = "The two passwords do not match." }
                        else {
                            busy = true; message = nil
                            Task {
                                switch await client.updatePassword(p1) {
                                case .ok:
                                    _ = await client.signOut(scope: "others")
                                    done = true
                                    message = "Password changed. Other phones were signed out."
                                case .err(_, let m, _): message = m
                                }
                                busy = false
                            }
                        }
                    }.disabled(busy)
                    Button("Cancel", role: .cancel) { dismiss() }
                }
            }
        }
        .navigationTitle("Change password")
    }
}
