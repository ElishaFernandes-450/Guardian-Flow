import SwiftUI
import UIKit
import GFCore

/// True right after first sign-in, until the compulsory app PIN (and Face ID/Touch ID, on a
/// phone that has it) are set up. Mirrors Android's `parentSetupNeeded` — the same gate that
/// keeps `AppLock` from ever locking someone out with no way back in.
func parentSetupNeeded(lock: LockSettings) -> Bool {
    let status = biometricStatus()
    let needsBio = (status == "ready" || status.hasPrefix("Add Face ID")) && !lock.biometric
    return !UserDefaults.standard.bool(forKey: "gf_parent_setup_done") || !lock.hasPin || needsBio
}

/// The first-time setup, shown once right after the first sign-in. A PIN is compulsory; Face ID
/// or Touch ID is compulsory too on a phone that has the hardware for it. Mirrors Android's
/// SetupWizard step for step, except the final step: Android's lists Android-only permissions for
/// the Kids app (usage access, overlay, device admin, activity log) that have no iPhone
/// equivalent, so this step instead says plainly what the iPhone Kids app can do today — pairing
/// only, with screen-time rules on hold (see ios/README.md).
struct SetupWizard: View {
    let onDone: () -> Void
    private let lock = LockSettings()

    @State private var step = 0
    @State private var tick = 0
    @State private var note: String?
    @State private var pinA = ""
    @State private var pinB = ""
    @State private var pinError: String?
    @Environment(\.scenePhase) private var scenePhase
    private let total = 5

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Set up Guardian Flow · \(step + 1) of \(total)")
                .font(.footnote).foregroundStyle(.secondary)
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    content
                }
            }
        }
        .padding()
        .onChange(of: step) { _ in note = nil }
        // Coming back from the phone's Settings (after adding Face ID/Touch ID) re-checks it.
        .onChange(of: scenePhase) { phase in if phase == .active { tick += 1 } }
    }

    @ViewBuilder private var content: some View {
        switch step {
        case 0:
            Text("Welcome. Let's set this phone up.").font(.title2.bold())
            Text("It takes about a minute. You will do these things now, so you never have to look for them in Settings:")
                .foregroundStyle(.secondary)
            tickRow("Make a PIN for the app", "Compulsory")
            tickRow("Turn on Face ID or Touch ID", "Compulsory on phones that have it")
            tickRow("Choose when the app locks itself", "")
            tickRow("See what to do on your child's iPhone", "")
            Button("Start") { step = 1 }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
        case 1:
            Text("1. Make an app PIN").font(.title2.bold())
            Text("Your child may pick up your phone. The PIN keeps your child's controls safe. It is saved on this phone only, scrambled.")
                .foregroundStyle(.secondary)
            if lock.hasPin {
                Label("PIN is set", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                Button("Next") { step = 2 }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            } else {
                SecureField("PIN (4 to 8 digits)", text: $pinA)
                    .keyboardType(.numberPad).textFieldStyle(.roundedBorder)
                    .onChange(of: pinA) { _ in pinA = String(pinA.filter(\.isNumber).prefix(PinRules.maxLength)) }
                SecureField("Type it again", text: $pinB)
                    .keyboardType(.numberPad).textFieldStyle(.roundedBorder)
                    .onChange(of: pinB) { _ in pinB = String(pinB.filter(\.isNumber).prefix(PinRules.maxLength)) }
                if let pinError { Text(pinError).foregroundStyle(.red) }
                Button("Save PIN") {
                    if !PinRules.isValid(pinA) { pinError = "Use 4 to 8 digits." }
                    else if PinRules.isWeak(pinA) { pinError = "That PIN is too easy to guess. Avoid 1234 or 0000." }
                    else if pinA != pinB { pinError = "The two PINs do not match." }
                    else { lock.setPin(pinA); pinError = nil; tick += 1 }
                }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            }
        case 2:
            let status = biometricStatus()
            Text("2. Face ID or Touch ID").font(.title2.bold())
            Text("Your phone checks it. Guardian Flow never sees or saves your face or fingerprint. It is compulsory so only you can open the controls.")
                .foregroundStyle(.secondary)
            if lock.biometric {
                Label("Face ID or Touch ID is on", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                Button("Next") { step = 3 }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            } else if status == "ready" {
                Button("Turn on now") {
                    askBiometric(title: "Turn on Face ID or Touch ID", onOk: { lock.biometric = true; tick += 1; note = nil }, onFail: { note = $0 })
                }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            } else if status.hasPrefix("Add Face ID") {
                Text(status).foregroundStyle(.orange)
                Button("Open phone settings to add one") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
                }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            } else {
                Text("\(status) Your PIN will protect the app instead.").foregroundStyle(.secondary)
                Button("Next") { step = 3 }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
            }
            if let note { Text(note).foregroundStyle(.red) }
        case 3:
            Text("3. When should the app lock?").font(.title2.bold())
            Text("Locks when nobody touches the screen for this long. You can change this later in Settings, then Security.")
                .foregroundStyle(.secondary)
            Picker("Lock after", selection: Binding(get: { lock.timeoutMin }, set: { lock.timeoutMin = $0 })) {
                ForEach(LockSettings.timeouts, id: \.self) { m in Text("\(m) min").tag(m) }
            }.pickerStyle(.segmented)
            Toggle("Lock when I leave the app", isOn: Binding(get: { lock.lockOnLeave }, set: { lock.lockOnLeave = $0 }))
            Text("Locks as soon as you switch to another app.").font(.footnote).foregroundStyle(.secondary)
            Button("Next") { step = 4 }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
        default:
            Text("4. Your child's iPhone").font(.title2.bold())
            Text("Install Guardian Flow Kids on your child's iPhone, open it, and type or scan the pairing code this app shows you.")
                .foregroundStyle(.secondary)
            tickRow("Pairing", "Code or QR code, then approve with the PIN this app shows you")
            tickRow("Camera permission", "Only needed if they scan the QR code instead of typing it")
            Text("Honest limit: on iPhone, Guardian Flow Kids can be paired and its screen watched live, but it cannot yet lock the phone, block apps, or collect an activity log the way the Android Kids app does.")
                .font(.footnote).foregroundStyle(.secondary)
            Button("Finish setup") { onDone() }.buttonStyle(.borderedProminent).frame(maxWidth: .infinity)
        }
    }

    private func tickRow(_ title: String, _ sub: String) -> some View {
        HStack(alignment: .top) {
            Image(systemName: "checkmark.circle.fill").foregroundStyle(.tint)
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                if !sub.isEmpty { Text(sub).font(.footnote).foregroundStyle(.secondary) }
            }
        }
    }
}
