import SwiftUI
import GFCore

/// Chooses what the child can use while their phone is otherwise locked (out of time, or outside
/// their schedule): emergency calling only, or any apps marked "unlimited". Mirrors the
/// "Lock screen settings" sheet in Android's `DeviceSettingsScreen`.
struct LockModeScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var mode = "emergency_only"
    @State private var loading = true
    @State private var saving = false
    @State private var error: String?

    var body: some View {
        Form {
            if loading {
                Section { ProgressView() }
            } else {
                Section("Choose what \(child.name) can use when the device is locked") {
                    Button {
                        mode = "emergency_only"
                    } label: {
                        optionRow(
                            title: "Emergency calling only",
                            subtitle: "\(child.name) will only have access to the phone dial in case they need to contact you",
                            selected: mode == "emergency_only"
                        )
                    }
                    Button {
                        mode = "unlimited_apps"
                    } label: {
                        optionRow(
                            title: "Unlimited-time apps",
                            subtitle: "\(child.name) will be able to use apps that you set as unlimited",
                            selected: mode == "unlimited_apps"
                        )
                    }
                }
                if let error { Section { Text(error).foregroundStyle(.red) } }
            }
        }
        .navigationTitle("Lock screen settings")
        .toolbar {
            ToolbarItem(placement: .confirmationAction) {
                Button(saving ? "Saving…" : "Save") { save() }.disabled(saving || loading)
            }
        }
        .task { await load() }
    }

    @ViewBuilder private func optionRow(title: String, subtitle: String, selected: Bool) -> some View {
        HStack(alignment: .top) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).foregroundStyle(.primary)
                Text(subtitle).font(.footnote).foregroundStyle(.secondary)
            }
            Spacer()
            if selected { Image(systemName: "checkmark").foregroundStyle(.tint) }
        }
    }

    private func load() async {
        let result = await family.controls(childId: child.id)
        loading = false
        switch result {
        case .ok(let controls): mode = controls?.lockMode ?? "emergency_only"
        case .err(_, let message, _): error = message
        }
    }

    private func save() {
        saving = true; error = nil
        Task {
            let result = await family.updateControls(childId: child.id, patch: ["lock_mode": mode])
            saving = false
            if case .err(_, let message, _) = result { error = message }
        }
    }
}
