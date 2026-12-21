import SwiftUI
import GFCore

/// The server this build talks to, shown as just its host (same idea as Android's `serverHost`:
/// strip the scheme and path, or say "not set"). Used by the "About this version" row.
func supabaseServerHost() -> String {
    let base = SupabaseConfig.fromInfoPlist().baseUrl
    let host = base.replacingOccurrences(of: "https://", with: "")
        .replacingOccurrences(of: "http://", with: "")
        .split(separator: "/").first.map(String.init) ?? ""
    return host.isEmpty ? "not set" : host
}

/// This build's version, read from the app's own Info.plist — never a guessed or hardcoded number.
func appVersionString() -> String {
    let v = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
    return "Guardian Flow Parents \(v)"
}

/// A one-time, 3-page welcome carousel shown before the first sign-in. Mirrors Android's
/// `WelcomeScreen` word for word.
struct WelcomeScreen: View {
    let onDone: () -> Void
    @State private var page = 0

    private let titles = ["Welcome to Guardian Flow Parents", "You stay in charge", "Simple and honest"]
    private let bodies = [
        "A calm place for your family to agree on screen time and keep phones safe.",
        "Every phone that joins needs your approval. You see how apps are used and whether the child app's switches are on.",
        "Your child is told what you can see. Guardian Flow works differently on different phones, and no app can promise to be unbreakable.",
    ]
    private let bullets = [
        ["Add a child with a QR picture or a short code", "Approve each phone yourself", "See screen time at a glance"],
        ["Codes expire after 15 minutes and work once", "You type a 6-digit number shown on the child's phone", "Too many wrong tries cancels the request"],
        ["Your child sees what you can see", "You can unlink a phone any time", "More controls are added step by step"],
    ]

    var body: some View {
        VStack {
            ScrollView {
                VStack(spacing: 10) {
                    Spacer().frame(height: 14)
                    if page == 0 {
                        Image(systemName: "shield.checkerboard").font(.system(size: 120)).foregroundStyle(.tint)
                    } else {
                        Image(systemName: page == 1 ? "lock.fill" : "info.circle.fill")
                            .font(.system(size: 60)).foregroundStyle(.blue)
                    }
                    Text(titles[page]).font(.title2.bold()).multilineTextAlignment(.center)
                    Text(bodies[page]).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    VStack(alignment: .leading, spacing: 10) {
                        ForEach(bullets[page], id: \.self) { b in
                            HStack(alignment: .top) {
                                Image(systemName: "checkmark.circle.fill").foregroundStyle(.teal)
                                Text(b)
                            }
                        }
                    }
                    .padding()
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 14))
                }
                .padding(.horizontal, 22)
            }
            HStack(spacing: 6) {
                ForEach(0..<3, id: \.self) { i in
                    Circle().fill(i == page ? Color.accentColor : Color.secondary.opacity(0.3)).frame(width: 7, height: 7)
                }
            }
            .padding(.top, 12)
            Button(page == 2 ? "Get started" : "Next") { if page == 2 { onDone() } else { page += 1 } }
                .buttonStyle(.borderedProminent).padding(.top, 14).padding(.horizontal, 22)
            if page > 0 {
                Button("Back") { page -= 1 }.padding(.bottom, 8)
            }
        }
    }
}

/// Shown while the app works out where to send the person (checking the stored session). Mirrors
/// Android's `BootScreen`: after 6 seconds it offers a retry, in case the network is stuck.
struct BootScreen: View {
    let onRetry: () -> Void
    @State private var slow = false

    var body: some View {
        VStack(spacing: 20) {
            Image(systemName: "shield.checkerboard").font(.system(size: 100)).foregroundStyle(.tint)
            ProgressView()
            if slow {
                Text("Taking longer than usual. Check your internet.")
                    .foregroundStyle(.secondary).multilineTextAlignment(.center)
                Button("Try again", action: onRetry)
            }
        }
        .padding(32)
        .task {
            try? await Task.sleep(nanoseconds: 6_000_000_000)
            if !Task.isCancelled { slow = true }
        }
    }
}

/// Shown when this build has no Supabase URL/key baked in, so it cannot sign anyone in. Mirrors
/// Android's `NotConnectedScreen`.
struct NotConnectedScreen: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .center, spacing: 16) {
                Spacer().frame(height: 24)
                Image(systemName: "shield.checkerboard").font(.system(size: 100)).foregroundStyle(.tint)
                Text("Not connected yet").font(.title2.bold())
                Text("This copy of the app was built without a server address, so it cannot sign anyone in.")
                    .foregroundStyle(.secondary).multilineTextAlignment(.center)
                HStack(alignment: .top) {
                    Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                    Text("The owner needs to add the server address and public key to the build settings, then build the app again. The steps are in the setup guide in the Guardian Flow project.")
                }
                .padding()
                .background(.quaternary, in: RoundedRectangle(cornerRadius: 14))
            }
            .padding(24)
        }
    }
}
