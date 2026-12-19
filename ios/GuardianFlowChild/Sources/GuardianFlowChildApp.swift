import SwiftUI
import GFCore

@main
struct GuardianFlowChildApp: App {
    var body: some Scene {
        WindowGroup {
            LinkPhoneScreen()
        }
    }
}

/// First real screen of the iPhone Kids app: typing in the pairing code a parent shows on their
/// phone. Camera QR scanning (the main way on Android, via AVFoundation here) is not wired up
/// yet — this screen deliberately starts with the no-camera fallback, since that path has to
/// exist and be solid either way (it's what the Android app falls back to on tablets with no
/// camera, or if the scanner fails to open).
///
/// This is a starting skeleton, not the finished app: enforcement (app limits, screen time,
/// location), the lock screen, activity log and everything else from the Android Kids app
/// (Enforcement.kt, ActivityLog.kt, ChildApp.kt) still needs to be built for iOS, and each of
/// those needs its own research into what iOS actually allows an app to do (iOS's rules for
/// parental-control apps are different from Android's — Apple's own Screen Time / Family
/// Controls framework is the likely real path for a lot of this, and needs a special Apple
/// entitlement, not just an App Store account).
struct LinkPhoneScreen: View {
    @State private var code: String = ""
    @State private var message: String?

    private var normalized: String { PairingRules.normalizeCode(code) }
    private var isValid: Bool { PairingRules.isValidCode(code) }

    var body: some View {
        NavigationStack {
            VStack(spacing: 20) {
                Image(systemName: "link.circle")
                    .font(.system(size: 56))
                    .foregroundStyle(.tint)
                Text("Link this phone")
                    .font(.title2.bold())
                Text("Ask your parent for the code on their screen, then type it below.")
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 24)

                TextField("Code", text: $code)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                    .multilineTextAlignment(.center)
                    .font(.title3.monospaced())
                    .padding()
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
                    .padding(.horizontal, 24)

                if !code.isEmpty {
                    Text(isValid ? PairingRules.prettyCode(normalized) : "Not a valid code yet")
                        .font(.footnote)
                        .foregroundStyle(isValid ? Color.gray : Color.red)
                }

                Button("Use this code") {
                    message = "Linking isn't connected to the server yet in this early build."
                }
                .buttonStyle(.borderedProminent)
                .disabled(!isValid)

                if let message {
                    Text(message)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal, 24)
                }
            }
            .padding()
            .navigationTitle("Guardian Flow Kids")
        }
    }
}
