import SwiftUI
import GFCore

@main
struct GuardianFlowParentApp: App {
    var body: some Scene {
        WindowGroup {
            RootScreen()
        }
    }
}

/// Picks sign-in or the home screen, the same way the Android app's `MainActivity` does, based
/// on whether a session is already stored.
struct RootScreen: View {
    private let client = SupabaseClient(
        cfg: SupabaseConfig.fromInfoPlist(),
        store: KeychainSessionStore(name: "parent")
    )
    @State private var signedIn: Bool?

    var body: some View {
        Group {
            if let signedIn {
                if signedIn {
                    HomeScreen(client: client)
                } else {
                    SignInScreen(client: client, onSignedIn: { self.signedIn = true })
                }
            } else {
                ProgressView()
            }
        }
        .task {
            signedIn = await client.hasSession
        }
    }
}

/// First real screen of the iPhone Parent app once signed in. This is a starting skeleton, not
/// the finished app: adding a child's phone and every control screen still need to be built —
/// the same ones already shipped on Android (AddPhone.kt, ControlScreens.kt, FamilyScreens.kt,
/// HomeScreens.kt, LiveScreens.kt, SecurityScreens.kt).
struct HomeScreen: View {
    let client: SupabaseClient
    @State private var signingOut = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Image(systemName: "shield.checkerboard")
                    .font(.system(size: 56))
                    .foregroundStyle(.tint)
                Text("Guardian Flow")
                    .font(.title2.bold())
                Text("You're signed in.")
                    .foregroundStyle(.secondary)
                Text("Adding a child's phone and the control screens are not built yet.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 32)
                Button("Sign out", role: .destructive) {
                    signingOut = true
                    Task {
                        _ = await client.signOut()
                        signingOut = false
                    }
                }
                .disabled(signingOut)
            }
            .padding()
            .navigationTitle("Guardian Flow")
        }
    }
}

/// Email/password sign-in, talking to the real server. Matches Android's sign-in behaviour
/// (AccountFlows.kt): the same server error becomes the same plain sentence on either phone.
struct SignInScreen: View {
    let client: SupabaseClient
    let onSignedIn: () -> Void

    @State private var email = ""
    @State private var password = ""
    @State private var error: String?
    @State private var working = false

    private var canSubmit: Bool {
        !working && email.contains("@") && password.count >= 6
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Image(systemName: "shield.checkerboard")
                    .font(.system(size: 56))
                    .foregroundStyle(.tint)
                Text("Sign in")
                    .font(.title2.bold())

                TextField("Email", text: $email)
                    .textContentType(.username)
                    .keyboardType(.emailAddress)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .padding()
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))

                SecureField("Password", text: $password)
                    .textContentType(.password)
                    .padding()
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))

                if let error {
                    Text(error).foregroundStyle(.red).font(.footnote).multilineTextAlignment(.center)
                }

                Button(working ? "Signing in…" : "Sign in") {
                    working = true
                    error = nil
                    Task {
                        let result = await client.signIn(email: email, password: password)
                        working = false
                        switch result {
                        case .ok: onSignedIn()
                        case .err(_, let message, _): error = message
                        }
                    }
                }
                .buttonStyle(.borderedProminent)
                .disabled(!canSubmit)
            }
            .padding(.horizontal, 24)
            .navigationTitle("Guardian Flow")
        }
    }
}
