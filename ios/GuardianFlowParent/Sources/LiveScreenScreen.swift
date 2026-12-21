import SwiftUI
import UIKit
import GFCore

/// Watch the child's screen live. Starts right away, with no question sent to the child. Android
/// itself still shows its own one-tap "Start now" box on the child's phone before any screen can
/// be captured - that belongs to Android, not to Guardian Flow, and no app can remove it. Only
/// the newest picture exists (about every 2 seconds); nothing is saved. Mirrors Android's
/// `LiveScreen` composable, without its staleness/timeout fine-tuning yet.
struct LiveScreenScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    let familyId: String
    let deviceId: String
    var kidsOld: Bool = false
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var commandId: String?
    @State private var status: String?
    @State private var frameImage: UIImage?
    @State private var frameAt: Date?
    @State private var error: String?
    @State private var busy = false
    @State private var pollTask: Task<Void, Never>?

    var body: some View {
        VStack(spacing: 16) {
            Text("This opens right away - \(child.name) is not asked, and nothing is shown on their screen while it runs. A small picture is sent every second or two, nothing is recorded, and it stops by itself after 10 minutes.")
                .font(.footnote).foregroundStyle(.secondary).padding(.horizontal)

            if kidsOld {
                Text("The Kids app on this phone is old. Install the newest Kids app first.")
                    .foregroundStyle(.orange).padding(.horizontal)
            }

            let live = status == "delivered"
            let waiting = commandId != nil && (status == nil || status == "pending")

            if live {
                ZStack {
                    Rectangle().fill(.black)
                    if let frameImage {
                        Image(uiImage: frameImage).resizable().scaledToFit()
                    } else {
                        Text("Waiting for the first picture…").foregroundStyle(.white.opacity(0.7))
                    }
                }
                .clipShape(RoundedRectangle(cornerRadius: 20))
                .frame(maxWidth: .infinity, minHeight: 300)
                .padding(.horizontal)

                Text(frameAt.map { "Live · updated \(Self.relative.localizedString(for: $0, relativeTo: Date()))" } ?? "Live")
                    .foregroundStyle(.green)

                Button("Stop", role: .destructive) { stop() }
                    .buttonStyle(.borderedProminent)
                    .tint(.red)
                    .padding(.horizontal)
            } else {
                if waiting { Text("Waiting for \(child.name) to allow it…").foregroundStyle(.secondary) }
                if status == "failed" { Text("\(child.name) said no, or it could not start. You can ask again.").foregroundStyle(.orange) }
                if status == "expired" { Text("No answer. The Kids app must be open or running on the phone. You can ask again.").foregroundStyle(.orange) }
                if status == "completed" { Text("The sharing ended.").foregroundStyle(.secondary) }

                Button(busy ? "Please wait…" : (waiting ? "Asking…" : "Ask to see \(child.name)'s screen")) { request() }
                    .buttonStyle(.borderedProminent)
                    .disabled(busy || waiting)
                    .padding(.horizontal)
            }

            if let error {
                Text(error).foregroundStyle(.red).padding(.horizontal)
            }
            Spacer()
        }
        .padding(.top)
        .navigationTitle("Live screen")
        .onDisappear { pollTask?.cancel() }
    }

    private static let relative: RelativeDateTimeFormatter = {
        let f = RelativeDateTimeFormatter()
        f.unitsStyle = .short
        return f
    }()

    private func request() {
        busy = true
        error = nil
        frameImage = nil
        status = nil
        Task {
            let result = await family.requestLive(familyId: familyId, childId: child.id, deviceId: deviceId)
            busy = false
            switch result {
            case .ok(let id):
                commandId = id
                startPolling(id)
            case .err(_, let message, _):
                error = message
            }
        }
    }

    private func stop() {
        commandId = nil
        frameImage = nil
        status = "completed"
        pollTask?.cancel()
        Task { _ = await family.stopLive(familyId: familyId, childId: child.id, deviceId: deviceId) }
    }

    private func startPolling(_ id: String) {
        pollTask?.cancel()
        pollTask = Task {
            let started = Date()
            while !Task.isCancelled {
                let statusResult = await family.commandStatus(id: id)
                if case .ok(let value) = statusResult { status = value }
                if status == "delivered" {
                    let frameResult = await family.liveFrame(familyId: familyId, childId: child.id)
                    if case .ok(let data) = frameResult, let image = UIImage(data: data) {
                        frameImage = image
                        frameAt = Date()
                    }
                }
                if status == "completed" || status == "failed" || status == "expired" { break }
                if status == "pending" && Date().timeIntervalSince(started) > 130 { status = "expired"; break }
                if Date().timeIntervalSince(started) > 11 * 60 { status = "lost"; break }
                try? await Task.sleep(nanoseconds: 2_000_000_000)
            }
            commandId = nil
        }
    }
}
