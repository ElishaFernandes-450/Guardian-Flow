import SwiftUI
import GFCore

/// The lock screen shown whenever the app is locked (idle timeout, backgrounded with "lock when
/// I leave" on, or just launched with a PIN already set). Mirrors Android's `LockScreen`.
struct LockScreen: View {
    let onSignOutToPassword: () -> Void
    @ObservedObject private var appLock = AppLock.shared
    private let lock = LockSettings()

    @State private var bioReady = false
    @State private var pin = ""
    @State private var message: String?
    @State private var wait = 0
    @State private var showPin = false
    @State private var asked = false

    var body: some View {
        VStack(spacing: 14) {
            Spacer().frame(height: 30)
            Image(systemName: "shield.checkerboard").font(.system(size: 64)).foregroundStyle(.tint)
            Text("Guardian Flow is locked").font(.title2.bold()).multilineTextAlignment(.center)
            Text("Unlock to see your family's information.").foregroundStyle(.secondary).multilineTextAlignment(.center)

            if bioReady {
                Button("Use Face ID or Touch ID") { message = nil; tryBiometric() }
                    .buttonStyle(.borderedProminent)
            }

            if lock.hasPin {
                if !showPin {
                    Button("Use my app PIN") { showPin = true }
                } else {
                    SecureField("App PIN", text: $pin)
                        .keyboardType(.numberPad)
                        .textFieldStyle(.roundedBorder)
                        .onChange(of: pin) { _ in pin = String(pin.filter(\.isNumber).prefix(PinRules.maxLength)) }
                    Button(wait > 0 ? "Wait \(wait)s" : "Unlock") {
                        guard wait == 0, !pin.isEmpty else { return }
                        switch lock.checkPin(pin) {
                        case .ok: appLock.unlock()
                        case .wrong(let tries): message = "That PIN is not right. \(tries) tries left before a short wait."; pin = ""
                        case .wait(let seconds): wait = seconds; message = "Too many wrong tries. Please wait."; pin = ""
                        case .noPin: message = "No PIN is set."
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(wait > 0)
                }
            }

            if let message { Text(message).foregroundStyle(.orange).multilineTextAlignment(.center) }

            Spacer().frame(height: 8)
            Text(
                !bioReady && !lock.hasPin
                    ? "No Face ID, Touch ID or PIN is set up, so use your account password."
                    : "Forgot your PIN or cannot use Face ID / Touch ID?"
            ).foregroundStyle(.secondary).multilineTextAlignment(.center).font(.footnote)
            Button("Sign out and use my password", action: onSignOutToPassword)
        }
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onAppear {
            bioReady = lock.biometric && biometricStatus() == "ready"
            showPin = !bioReady && lock.hasPin
            wait = lock.waitSeconds()
            if bioReady && !asked { asked = true; tryBiometric() }
        }
    }

    private func tryBiometric() {
        askBiometric(title: "Unlock Guardian Flow", onOk: { appLock.unlock() }, onFail: { message = $0 })
    }
}

/// The "Security" menu: automatic lock, Face ID/Touch ID, app PIN, two-step login, phone-unlock
/// backup code, change password, active sessions. Mirrors Android's `SecurityScreen`.
struct SecurityScreen: View {
    let client: SupabaseClient
    let familyId: String?
    let onSignedOut: () -> Void

    private let lock = LockSettings()
    @State private var tick = 0
    @State private var note: String?
    @State private var pinSheet: PinSheetKind?
    @State private var timeoutSheet = false
    @State private var showTwoStep = false
    @State private var showRecovery = false
    @State private var showChangePassword = false
    @State private var showSessions = false

    var body: some View {
        List {
            Section {
                Picker("Automatic lock", selection: Binding(
                    get: { lock.timeoutMin },
                    set: { lock.timeoutMin = $0; tick += 1 }
                )) {
                    ForEach(LockSettings.timeouts, id: \.self) { m in
                        Text("\(m) minute\(m == 1 ? "" : "s")").tag(m)
                    }
                }
                Text("Locks when nobody touches the screen for this long").font(.footnote).foregroundStyle(.secondary)

                Toggle("Lock when I leave the app", isOn: Binding(get: { lock.lockOnLeave }, set: { lock.lockOnLeave = $0; tick += 1 }))
                Text("Locks as soon as you switch to another app. The screen turning off always locks.").font(.footnote).foregroundStyle(.secondary)

                Toggle("Face ID or Touch ID", isOn: Binding(
                    get: { lock.biometric },
                    set: { on in
                        if !on { lock.biometric = false; tick += 1; note = nil }
                        else {
                            let status = biometricStatus()
                            if status != "ready" { note = status }
                            else { askBiometric(title: "Turn on Face ID or Touch ID", onOk: { lock.biometric = true; tick += 1; note = nil }, onFail: { note = $0 }) }
                        }
                    }
                ))
                Text(biometricStatus() == "ready" ? "Your phone checks it. Guardian Flow never sees or stores it." : biometricStatus())
                    .font(.footnote).foregroundStyle(.secondary)
            }

            Section {
                Button {
                    pinSheet = lock.hasPin ? .change : .set
                } label: {
                    HStack {
                        Text("App PIN")
                        Spacer()
                        Text(lock.hasPin ? "On" : "Not set").foregroundStyle(.secondary)
                    }
                }
                Button("Two-step login") { showTwoStep = true }
                if familyId != nil {
                    Button("Phone unlock backup code") { showRecovery = true }
                }
                Button("Change password") { showChangePassword = true }
                Button("Active sessions") { showSessions = true }
            }

            if let note { Section { Text(note).foregroundStyle(.orange) } }

            Section {
                Text("Your account password is always the last way in: use \"Sign out and use my password\" on the lock screen.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section {
                Text("Not built yet: recovery codes for two-step login, security alerts by email, passkeys for the website, and asking for your password again before big changes. Do not rely on them.")
                    .font(.footnote).foregroundStyle(.orange)
            }
        }
        .id(tick)
        .navigationTitle("Security")
        .sheet(item: $pinSheet) { kind in NavigationStack { PinSheet(kind: kind, lock: lock) { tick += 1 } } }
        .sheet(isPresented: $showChangePassword) { NavigationStack { ChangePasswordScreen(client: client) } }
        .navigationDestination(isPresented: $showTwoStep) { TwoStepScreen(client: client) }
        .navigationDestination(isPresented: $showRecovery) {
            if let familyId { RecoveryScreen(client: client, familyId: familyId) }
        }
        .navigationDestination(isPresented: $showSessions) { SessionsScreen(client: client, onSignedOut: onSignedOut) }
    }
}

enum PinSheetKind: String, Identifiable { case set, change; var id: String { rawValue } }

/// Setting, changing or removing the app PIN. Mirrors Android's PIN `AlertDialog`.
struct PinSheet: View {
    let kind: PinSheetKind
    let lock: LockSettings
    let onChanged: () -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var current = ""
    @State private var a = ""
    @State private var b = ""
    @State private var err: String?

    var body: some View {
        Form {
            if kind == .change {
                SecureField("Current PIN", text: $current).keyboardType(.numberPad)
                    .onChange(of: current) { _ in current = String(current.filter(\.isNumber).prefix(PinRules.maxLength)) }
            }
            SecureField(kind == .set ? "New PIN (4 to 8 digits)" : "New PIN (leave empty to remove)", text: $a)
                .keyboardType(.numberPad)
                .onChange(of: a) { _ in a = String(a.filter(\.isNumber).prefix(PinRules.maxLength)) }
            if !a.isEmpty {
                SecureField("Type the new PIN again", text: $b)
                    .keyboardType(.numberPad)
                    .onChange(of: b) { _ in b = String(b.filter(\.isNumber).prefix(PinRules.maxLength)) }
            }
            if let err { Text(err).foregroundStyle(.red) }
        }
        .navigationTitle(kind == .set ? "Set an app PIN" : "App PIN")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button("Save") {
                    if kind == .change {
                        switch lock.checkPin(current) {
                        case .ok: break
                        case .wait(let s): err = "Too many wrong tries. Wait \(s)s."; return
                        default: err = "The current PIN is not right."; return
                        }
                    }
                    if a.isEmpty && kind == .change {
                        lock.clearPin(); onChanged(); dismiss(); return
                    }
                    if !PinRules.isValid(a) { err = "Use 4 to 8 digits." }
                    else if PinRules.isWeak(a) { err = "That PIN is too easy to guess. Avoid 1234 or 0000." }
                    else if a != b { err = "The two PINs do not match." }
                    else { lock.setPin(a); onChanged(); dismiss() }
                }
            }
        }
    }
}

/// Where this account is signed in, and signing other phones out. Mirrors Android's `SessionsScreen`.
struct SessionsScreen: View {
    let client: SupabaseClient
    let onSignedOut: () -> Void
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var sessions: [SessionRow] = []
    @State private var error: String?
    @State private var confirmAll = false

    var body: some View {
        List {
            if let error { Section { Text(error).foregroundStyle(.red) } }
            ForEach(sessions) { s in
                Section {
                    Text(s.isCurrent ? "This phone" : s.device)
                    Text(sessionSubtitle(s)).font(.footnote).foregroundStyle(.secondary)
                    if !s.isCurrent {
                        Button("Sign out this session", role: .destructive) {
                            Task { let r = await family.revokeSession(id: s.id); if case .err(_, let m, _) = r { error = m }; await load() }
                        }
                    }
                }
            }
            Section {
                Button("Sign out everywhere", role: .destructive) { confirmAll = true }
                Text("A phone you sign out can still show information for a short while (usually up to an hour) until its temporary login pass runs out. It cannot get a new pass.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
        }
        .navigationTitle("Active sessions")
        .task { await load() }
        .alert("Sign out everywhere?", isPresented: $confirmAll) {
            Button("Cancel", role: .cancel) {}
            Button("Sign out everywhere", role: .destructive) {
                Task {
                    let r = await client.signOut(scope: "global")
                    if case .err(_, let m, _) = r { error = m } else { onSignedOut() }
                }
            }
        } message: {
            Text("Every phone, including this one, will be signed out. You will need your password to sign in again.")
        }
    }

    private func sessionSubtitle(_ s: SessionRow) -> String {
        var t = "Last active \(agoTextGF(s.updated)) · signed in \(agoTextGF(s.created))"
        if let ip = s.ip { t += " · \(ip)" }
        return t
    }

    private func load() async {
        switch await family.sessions() {
        case .ok(let value): sessions = value; error = nil
        case .err(_, let m, _): error = m
        }
    }
}

/// Same rough buckets as Android's `agoText` helper, so the two apps read the same.
func agoTextGF(_ date: Date?) -> String {
    guard let date else { return "unknown" }
    let seconds = max(0, Int(Date().timeIntervalSince(date)))
    if seconds < 60 { return "just now" }
    if seconds < 3600 { return "\(seconds / 60)m ago" }
    if seconds < 86400 { return "\(seconds / 3600)h ago" }
    return "\(seconds / 86400)d ago"
}

/// Mirrors Android's `isOnline`: a phone counts as online if it's checked in within the last 25 minutes.
func isOnlineGF(_ lastSeen: Date?) -> Bool {
    guard let lastSeen else { return false }
    return Date().timeIntervalSince(lastSeen) < 25 * 60
}

/// Mirrors Android's `kidsAppIsOld`: true if the reported Kids-app version is older than 0.7.0.
func kidsAppIsOldGF(_ version: String?) -> Bool {
    guard let version, !version.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
    let have = version.split(separator: ".").compactMap { Int($0) }
    let need = [0, 7, 0]
    for i in 0..<3 {
        let h = i < have.count ? have[i] : 0
        if h != need[i] { return h < need[i] }
    }
    return false
}
