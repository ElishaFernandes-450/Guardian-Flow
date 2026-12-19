import SwiftUI
import UIKit
import GFCore

@main
struct GuardianFlowChildApp: App {
    var body: some Scene {
        WindowGroup {
            LinkPhoneScreen(pairing: ChildPairing(
                client: SupabaseClient(cfg: SupabaseConfig.fromInfoPlist(), store: KeychainSessionStore(name: "child")),
                installStore: UserDefaultsInstallIdStore()
            ))
        }
    }
}

/// What this screen is showing right now.
private enum LinkState: Equatable {
    case enteringCode
    case redeeming
    case waitingForApproval(pin: String, familyName: String)
    case linked(childName: String)
    case failed(message: String)
}

/// First real screen of the iPhone Kids app: scanning or typing in the pairing code a parent
/// shows on their phone, then waiting for the parent to approve this phone, same two-step flow as
/// Android's `ChildApp.kt` (redeem → show the PIN → poll `pendingState()` → `confirm()` once
/// approved). If the device has no camera, or the person declines the camera permission, the
/// screen falls back to typing the code — the same fallback Android uses on a tablet with no
/// camera.
///
/// This is a starting skeleton, not the finished app: enforcement (app limits, screen time,
/// location) and the lock screen are on hold for now — they need Apple's Family Controls system,
/// which needs the child's phone in the parent's Apple Family Sharing group and a separate
/// approval from Apple to publish the app, not just an App Store account. Activity log and
/// everything else from the Android Kids app (Enforcement.kt, ActivityLog.kt, ChildApp.kt) is
/// still to be built.
struct LinkPhoneScreen: View {
    let pairing: ChildPairing

    @State private var code: String = ""
    @State private var state: LinkState = .enteringCode
    @State private var pollTask: Task<Void, Never>?
    @State private var showScanner = false
    @State private var scannerUnavailable = false

    private var normalized: String { PairingRules.normalizeCode(code) }
    private var isValid: Bool { PairingRules.isValidCode(code) }

    var body: some View {
        NavigationStack {
            VStack(spacing: 20) {
                Image(systemName: icon)
                    .font(.system(size: 56))
                    .foregroundStyle(.tint)

                switch state {
                case .enteringCode, .redeeming, .failed:
                    entryForm
                case .waitingForApproval(let pin, let familyName):
                    waitingView(pin: pin, familyName: familyName)
                case .linked(let childName):
                    linkedView(childName: childName)
                }
            }
            .padding()
            .navigationTitle("Guardian Flow Kids")
        }
        .onDisappear { pollTask?.cancel() }
        .sheet(isPresented: $showScanner) {
            QRScannerView(
                onScanned: { text in
                    showScanner = false
                    if let scannedCode = PairingRules.codeFromScan(text) {
                        code = scannedCode
                        redeem()
                    }
                },
                onUnavailable: {
                    showScanner = false
                    scannerUnavailable = true
                }
            )
            .ignoresSafeArea()
        }
    }

    private var icon: String {
        switch state {
        case .linked: return "checkmark.circle.fill"
        case .waitingForApproval: return "hourglass"
        default: return "link.circle"
        }
    }

    @ViewBuilder private var entryForm: some View {
        Text("Link this phone")
            .font(.title2.bold())
        Text(scannerUnavailable
             ? "Ask your parent for the code on their screen, then type it below."
             : "Scan the QR code on your parent's screen, or type the code below.")
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 24)

        if !scannerUnavailable {
            Button {
                showScanner = true
            } label: {
                Label("Scan QR code", systemImage: "qrcode.viewfinder")
            }
            .buttonStyle(.bordered)
            .disabled(state == .redeeming)
        }

        TextField("Code", text: $code)
            .textInputAutocapitalization(.characters)
            .autocorrectionDisabled()
            .multilineTextAlignment(.center)
            .font(.title3.monospaced())
            .padding()
            .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
            .padding(.horizontal, 24)
            .disabled(state == .redeeming)

        if !code.isEmpty {
            Text(isValid ? PairingRules.prettyCode(normalized) : "Not a valid code yet")
                .font(.footnote)
                .foregroundStyle(isValid ? Color.gray : Color.red)
        }

        Button(state == .redeeming ? "Linking…" : "Use this code") {
            redeem()
        }
        .buttonStyle(.borderedProminent)
        .disabled(!isValid || state == .redeeming)

        if case .failed(let message) = state {
            Text(message)
                .font(.footnote)
                .foregroundStyle(.red)
                .multilineTextAlignment(.center)
                .padding(.horizontal, 24)
        }
    }

    @ViewBuilder private func waitingView(pin: String, familyName: String) -> some View {
        Text("Waiting for your parent")
            .font(.title2.bold())
        Text(familyName.isEmpty ? "Show your parent this number so they can approve this phone."
                                 : "Show your parent this number so they can approve this phone for \(familyName).")
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 24)
        Text(pin)
            .font(.system(size: 40, weight: .bold, design: .monospaced))
            .padding()
    }

    @ViewBuilder private func linkedView(childName: String) -> some View {
        Text("You're all set")
            .font(.title2.bold())
        Text(childName.isEmpty ? "This phone is linked." : "This phone is linked for \(childName).")
            .foregroundStyle(.secondary)
            .multilineTextAlignment(.center)
            .padding(.horizontal, 24)
    }

    private func redeem() {
        state = .redeeming
        Task {
            let device = UIDevice.current
            let result = await pairing.redeem(
                code: normalized,
                deviceName: device.name,
                model: deviceModelIdentifier(),
                osVersion: device.systemVersion,
                appVersion: (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String) ?? "0"
            )
            switch result {
            case .ok(let redeemed):
                state = .waitingForApproval(pin: redeemed.pin, familyName: redeemed.familyName)
                startPolling()
            case .err(_, let message, _):
                state = .failed(message: message)
            }
        }
    }

    private func startPolling() {
        pollTask?.cancel()
        pollTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 3_000_000_000)
                if Task.isCancelled { return }
                let result = await pairing.pendingState()
                switch result {
                case .ok(.approved):
                    let confirmed = await pairing.confirm()
                    if case .ok(let linked) = confirmed {
                        state = .linked(childName: linked.childName)
                        return
                    }
                case .ok(.missing):
                    state = .failed(message: "This request is no longer waiting. Ask your parent for a new code.")
                    return
                case .ok(.waiting), .ok(.active):
                    continue
                case .err(_, let message, _):
                    state = .failed(message: message)
                    return
                }
            }
        }
    }
}

/// "iPhone15,3" rather than the marketing name — not shown to the person, only sent to the
/// server so a parent's device list can tell phones apart.
private func deviceModelIdentifier() -> String {
    var systemInfo = utsname()
    uname(&systemInfo)
    let machineMirror = Mirror(reflecting: systemInfo.machine)
    return machineMirror.children.reduce(into: "") { result, element in
        guard let value = element.value as? Int8, value != 0 else { return }
        result += String(UnicodeScalar(UInt8(value)))
    }
}
