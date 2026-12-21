import SwiftUI
import GFCore

@main
struct GuardianFlowParentApp: App {
    init() {
        // Must happen before the app finishes launching, so this runs here rather than in a
        // view's .task. See DeviceWatch.swift for how little iOS actually promises once
        // registered - this is best-effort, unlike Android's WorkManager-based check.
        DeviceWatch.registerBackgroundTask()
    }

    var body: some Scene {
        WindowGroup {
            RootScreen()
        }
    }
}

/// Picks the boot screen, the one-time welcome carousel, a not-connected notice, sign-in, the
/// setup wizard, the lock screen, or the home screen — the same order as Android's `MainActivity`
/// `route()` + `AppLock` — based on whether this build is configured, whether a session is
/// already stored, and whether the app is currently locked.
struct RootScreen: View {
    private let client = SupabaseClient(
        cfg: SupabaseConfig.fromInfoPlist(),
        store: KeychainSessionStore(name: "parent")
    )
    @State private var booting = true
    @State private var welcomed = UserDefaults.standard.bool(forKey: "gf_welcomed")
    @State private var signedIn: Bool?
    @State private var setupNeeded = false
    @StateObject private var appLock = AppLock.shared
    private let lock = LockSettings()
    @Environment(\.scenePhase) private var scenePhase

    /// False when neither a PIN nor Face ID/Touch ID is set up — there would be nothing to
    /// unlock with, so there is no point locking (Android has a one-time rough edge here where it
    /// locks anyway on the very first launch with no way in but a full sign-out; this skips that).
    private var hasLockMethod: Bool { lock.hasPin || (lock.biometric && biometricStatus() == "ready") }

    var body: some View {
        Group {
            if booting {
                BootScreen(onRetry: { Task { await bootCheck() } })
            } else if !welcomed {
                WelcomeScreen(onDone: {
                    UserDefaults.standard.set(true, forKey: "gf_welcomed")
                    welcomed = true
                })
            } else if !client.isConfigured {
                NotConnectedScreen()
            } else if let signedIn {
                if signedIn {
                    if setupNeeded {
                        SetupWizard(onDone: {
                            UserDefaults.standard.set(true, forKey: "gf_parent_setup_done")
                            setupNeeded = parentSetupNeeded(lock: lock)
                            Task { await DeviceWatch.requestNotificationPermissionIfNeeded() }
                        })
                    } else if appLock.locked {
                        LockScreen(onSignOutToPassword: {
                            Task { _ = await client.signOut(scope: "local"); appLock.unlock(); self.signedIn = false }
                        })
                    } else {
                        HomeScreen(client: client, onSignedOut: { appLock.unlock(); self.signedIn = false })
                            // Any real touch anywhere in the home screen counts as activity, so the
                            // idle timer resets — same idea as Android's AppLock.touch() being called
                            // from a global touch listener.
                            .simultaneousGesture(DragGesture(minimumDistance: 0).onChanged { _ in appLock.touch() })
                    }
                } else {
                    SignInScreen(client: client, onSignedIn: {
                        self.signedIn = true
                        appLock.started = true
                        setupNeeded = parentSetupNeeded(lock: lock)
                        appLock.locked = hasLockMethod
                    })
                }
            } else {
                ProgressView()
            }
        }
        .task { await bootCheck() }
        .onChange(of: scenePhase) { phase in
            guard signedIn == true, !setupNeeded, appLock.started, !appLock.locked, hasLockMethod else { return }
            switch phase {
            case .background:
                // Unlike Android, iOS has no way to tell "the screen turned off" apart from
                // "switched to another app" — both show up as the same .background transition. So
                // this one setting governs both here; the idle timeout below is what still locks
                // things after a screen-off if this is left off.
                if lock.lockOnLeave { appLock.locked = true }
                DeviceWatch.scheduleNext()
            case .active:
                if PinRules.idleExpired(idleMs: appLock.idleMs(), timeoutMinutes: lock.timeoutMin) {
                    appLock.locked = true
                }
                Task { await DeviceWatch.runCheck(client: client) }
            default: break
            }
        }
    }

    private func bootCheck() async {
        booting = true
        let has = await client.hasSession
        signedIn = has
        if has {
            appLock.started = true
            setupNeeded = parentSetupNeeded(lock: lock)
            appLock.locked = hasLockMethod
            // Foreground is the one time this check is dependable on iOS - see DeviceWatch.swift.
            Task { await DeviceWatch.runCheck(client: client) }
        }
        booting = false
    }
}

/// First real screen of the iPhone Parent app once signed in: the family's children, adding a
/// child, adding/approving a child's phone, and every control screen Android ships (limits,
/// schedules, location, live screen, security) — see FamilyScreen.swift and friends.
struct HomeScreen: View {
    let client: SupabaseClient
    let onSignedOut: () -> Void

    var body: some View {
        NavigationStack {
            FamilyScreen(client: client, onSignedOut: onSignedOut)
        }
    }
}

/// Email/password sign-in and account creation, talking to the real server. Matches Android's
/// `AuthScreen` (AccountFlows.kt / ParentApp.kt): the same server error becomes the same plain
/// sentence on either phone, and two-step login is asked for here, right after a correct password.
struct SignInScreen: View {
    let client: SupabaseClient
    let onSignedIn: () -> Void
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var creating = false
    @State private var email = ""
    @State private var password = ""
    @State private var error: String?
    @State private var good = false
    @State private var working = false
    @State private var showForgot = false
    @State private var mfaFactor: MfaFactor?

    private var canSubmit: Bool {
        !working && email.contains("@") && email.contains(".") && password.count >= 8
    }

    var body: some View {
        NavigationStack {
            if let mfaFactor {
                MfaChallengeScreen(
                    client: client, factor: mfaFactor,
                    onDone: { self.mfaFactor = nil; onSignedIn() },
                    onCancel: { self.mfaFactor = nil; Task { _ = await client.signOut(scope: "local") } }
                )
            } else {
                VStack(spacing: 16) {
                    Image(systemName: "shield.checkerboard")
                        .font(.system(size: 56))
                        .foregroundStyle(.tint)
                    Text(creating ? "Create your account" : "Sign in")
                        .font(.title2.bold())
                    Text(creating ? "For the parent. Your children's phones join later." : "Welcome back.")
                        .foregroundStyle(.secondary)

                    TextField("Email", text: $email)
                        .textContentType(.username)
                        .keyboardType(.emailAddress)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .padding()
                        .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))

                    SecureField("Password (8 or more)", text: $password)
                        .textContentType(creating ? .newPassword : .password)
                        .padding()
                        .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))

                    if let error {
                        Text(error).foregroundStyle(good ? .green : .red).font(.footnote).multilineTextAlignment(.center)
                    }

                    Button(working ? "Please wait…" : (creating ? "Create account" : "Sign in")) {
                        working = true
                        error = nil
                        Task {
                            if creating {
                                switch await client.signUp(email: email, password: password) {
                                case .ok(.signedIn): working = false; onSignedIn()
                                case .ok(.needsEmailConfirmation):
                                    working = false; good = true; creating = false
                                    error = "Almost done. If \(email.trimmingCharacters(in: .whitespaces)) is a new email, we sent a message there. Open it, tap the link to confirm, then sign in here. If you already have an account with this email, no message is sent. Just sign in."
                                case .err(_, let message, _): working = false; good = false; error = message
                                }
                            } else {
                                switch await client.signIn(email: email, password: password) {
                                case .ok:
                                    switch await family.verifiedFactor() {
                                    case .ok(let factor):
                                        working = false
                                        if let factor { mfaFactor = factor } else { onSignedIn() }
                                    case .err(_, let message, _):
                                        working = false; good = false; error = message
                                        _ = await client.signOut(scope: "local")
                                    }
                                case .err(_, let message, _): working = false; good = false; error = message
                                }
                            }
                        }
                    }
                    .buttonStyle(.borderedProminent)
                    .disabled(!canSubmit)

                    Button(creating ? "I already have an account" : "Create a new account") {
                        creating.toggle(); error = nil
                    }
                    if !creating {
                        Button("Forgot password?") { showForgot = true; error = nil }
                    }
                }
                .padding(.horizontal, 24)
                .navigationTitle("Guardian Flow")
                .sheet(isPresented: $showForgot) {
                    NavigationStack {
                        ForgotPasswordScreen(client: client, startEmail: email, onSignedIn: { showForgot = false; onSignedIn() })
                    }
                }
            }
        }
    }
}
