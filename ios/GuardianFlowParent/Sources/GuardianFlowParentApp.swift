import SwiftUI
import GFCore

@main
struct GuardianFlowParentApp: App {
    var body: some Scene {
        WindowGroup {
            HomeScreen()
        }
    }
}

/// First real screen of the iPhone Parent app. This is a starting skeleton, not the finished
/// app: it only proves the pipeline end to end (config reaches the app, the shared GFCore logic
/// runs on-device). Sign-in, family setup, the pairing flow and every control screen still need
/// to be built — the same ones already shipped on Android (AccountFlows.kt, AddPhone.kt,
/// ControlScreens.kt, FamilyScreens.kt, HomeScreens.kt, LiveScreens.kt, SecurityScreens.kt).
struct HomeScreen: View {
    private let config = SupabaseConfig.fromInfoPlist()

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Image(systemName: "shield.checkerboard")
                    .font(.system(size: 56))
                    .foregroundStyle(.tint)
                Text("Guardian Flow")
                    .font(.title2.bold())
                Text(config.isConfigured
                     ? "Connected to the server."
                     : "Not connected to the server yet.")
                    .foregroundStyle(.secondary)
                Text("This is an early build. Sign-in and adding a child's phone are not built yet.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 32)
            }
            .padding()
            .navigationTitle("Guardian Flow")
        }
    }
}
