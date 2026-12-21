import SwiftUI
import UIKit
import GFCore

/// One child's controls and phones. A growing slice of Android's ControlScreens.kt — lock now,
/// bonus time, daily limit, location sharing, managing linked phones, screen time, the activity
/// log, per-app rules, the weekly schedule/downtime/school hours/web filter/emergency contacts
/// screen, the live screen, and deleting the child (with their phones and records).
struct ChildDetailScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    let familyId: String
    var onChildDeleted: () -> Void = {}
    private var family: ParentFamily { ParentFamily(client: client) }
    @Environment(\.dismiss) private var dismiss

    @State private var controls: ChildControls?
    @State private var devices: [DeviceRow] = []
    @State private var dailyLimitText: String = ""
    @State private var locationSharing = false
    @State private var lastLocation: LocPoint?
    @State private var locationLoaded = false
    @State private var error: String?
    @State private var busy = false
    @State private var addingPhone = false
    @State private var renamingDevice: DeviceRow?
    @State private var renameText = ""
    @State private var revokingDevice: DeviceRow?
    @State private var confirmDelete = false
    @State private var deleting = false
    @State private var deleteError: String?

    var body: some View {
        List {
            Section("Right now") {
                Toggle("Locked", isOn: Binding(
                    get: { controls?.isLocked ?? false },
                    set: { setLocked($0) }
                ))
                .disabled(busy)

                if let controls, controls.isBonusActive() {
                    Text("Bonus time is active.").foregroundStyle(.secondary)
                }

                HStack {
                    Button("+15 min bonus") { setBonus(minutes: 15) }
                    Spacer()
                    Button("+30 min bonus") { setBonus(minutes: 30) }
                    Spacer()
                    Button("End bonus") { setBonus(minutes: nil) }
                }
                .buttonStyle(.bordered)
                .disabled(busy)
            }

            Section("Daily limit") {
                HStack {
                    TextField("Minutes (blank = no limit)", text: $dailyLimitText)
                        .keyboardType(.numberPad)
                    Button("Save") { saveDailyLimit() }
                        .disabled(busy)
                }
            }

            Section("Location") {
                Toggle("Share \(child.name)'s location", isOn: $locationSharing)
                    .disabled(busy)
                    .onChange(of: locationSharing) { newValue in setLocationSharing(newValue) }
                if !locationSharing {
                    Text("Location sharing is off. Switch it on above. \(child.name) is told on the Kids app, and the phone must keep Location on.")
                        .font(.footnote).foregroundStyle(.secondary)
                } else {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("Last known place").font(.headline)
                        if !locationLoaded {
                            Text("Loading…").foregroundStyle(.secondary)
                        } else if let loc = lastLocation {
                            Text(String(format: "%.5f, %.5f", loc.lat, loc.lng)).font(.title3)
                            Text(agoTextGF(loc.recordedAt) + (loc.accuracyMeters.map { " · accurate to about \(Int($0)) m" } ?? ""))
                                .font(.footnote).foregroundStyle(.secondary)
                            Button("Open in Maps") {
                                let label = child.name.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? child.name
                                if let url = URL(string: "https://maps.apple.com/?ll=\(loc.lat),\(loc.lng)&q=\(label)") {
                                    UIApplication.shared.open(url)
                                }
                            }
                        } else {
                            Text("No location yet. The phone sends it every few minutes once Location is on and set to \"Always\".")
                                .foregroundStyle(.secondary)
                        }
                    }
                }
            }

            Section("Phones") {
                if devices.isEmpty {
                    Text("No phones linked yet.").foregroundStyle(.secondary)
                }
                ForEach(devices.filter { $0.childId == child.id }) { device in
                    if device.isActive {
                        NavigationLink {
                            LiveScreenScreen(client: client, child: child, familyId: familyId, deviceId: device.id, kidsOld: kidsAppIsOldGF(device.appVersion))
                        } label: {
                            deviceRow(device)
                        }
                        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                            Button("Remove", role: .destructive) { revokingDevice = device }
                            Button("Rename") {
                                renameText = device.name
                                renamingDevice = device
                            }
                            .tint(.blue)
                        }
                    } else {
                        deviceRow(device)
                            .swipeActions(edge: .trailing, allowsFullSwipe: false) {
                                Button("Remove", role: .destructive) { revokingDevice = device }
                                Button("Rename") {
                                    renameText = device.name
                                    renamingDevice = device
                                }
                                .tint(.blue)
                            }
                    }
                }
                Button("Add a phone") { addingPhone = true }
            }

            Section {
                NavigationLink("View screen time") {
                    UsageScreen(client: client, child: child)
                }
                NavigationLink("View activity log") {
                    ActivityLogScreen(client: client, child: child)
                }
                NavigationLink("Manage apps") {
                    AppRulesScreen(client: client, child: child, familyId: familyId)
                }
                NavigationLink("Schedule, downtime and web filter") {
                    ScheduleScreen(client: client, child: child)
                }
                NavigationLink("Parent access code") {
                    AccessCodeScreen(client: client, child: child)
                }
                NavigationLink("Lock screen settings") {
                    LockModeScreen(client: client, child: child)
                }
                NavigationLink("Calls & messages") {
                    CallsMessagesScreen(client: client, child: child, familyId: familyId)
                }
                NavigationLink("Smart alerts") {
                    SmartAlertsScreen(client: client, child: child)
                }
                NavigationLink("Call recordings") {
                    CallRecordingsScreen(client: client, child: child)
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }

            Section {
                Button(deleting ? "Deleting…" : "Delete \(child.name)", role: .destructive) { confirmDelete = true }
                    .disabled(deleting)
                if let deleteError { Text(deleteError).foregroundStyle(.red) }
                Text("Saved. The child's phone follows this within a few seconds while the Kids app is running.")
                    .font(.caption).foregroundStyle(.secondary)
            }
        }
        .navigationTitle(child.name)
        .task { await load() }
        .sheet(isPresented: $addingPhone, onDismiss: { Task { await load() } }) {
            NavigationStack {
                AddPhoneScreen(client: client, child: child)
            }
        }
        .alert("Rename phone", isPresented: Binding(
            get: { renamingDevice != nil },
            set: { if !$0 { renamingDevice = nil } }
        )) {
            TextField("Name", text: $renameText)
            Button("Cancel", role: .cancel) { renamingDevice = nil }
            Button("Save") {
                if let device = renamingDevice { rename(device, to: renameText) }
                renamingDevice = nil
            }
        }
        .alert("Remove this phone?", isPresented: Binding(
            get: { revokingDevice != nil },
            set: { if !$0 { revokingDevice = nil } }
        )) {
            Button("Cancel", role: .cancel) { revokingDevice = nil }
            Button("Remove", role: .destructive) {
                if let device = revokingDevice { revoke(device) }
                revokingDevice = nil
            }
        } message: {
            Text("This phone will stop being supervised until it's linked again.")
        }
        .alert("Delete \(child.name)?", isPresented: $confirmDelete) {
            Button("Cancel", role: .cancel) {}
            Button("Delete", role: .destructive) { deleteChild() }
        } message: {
            Text("This removes \(child.name), any linked phone and the saved screen-time records. It cannot be undone. It works even if no phone is linked.")
        }
    }

    @ViewBuilder
    private func deviceRow(_ device: DeviceRow) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(device.name)
            if device.isActive {
                let online = isOnlineGF(device.lastSeen)
                Text((online ? "Online" : "Last seen \(agoTextGF(device.lastSeen))") + (device.battery.map { " · \($0)%" } ?? ""))
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                if device.switchesOk == false {
                    Text("One or more switches are off on the phone. Ask \(child.name) to open Guardian Flow Kids.")
                        .font(.footnote).foregroundStyle(.orange)
                }
                if kidsAppIsOldGF(device.appVersion) {
                    Text("The Kids app on this phone is old" + (device.appVersion.map { " (version \($0))" } ?? "") + ". Install the newest Kids app so apps, limits and location work.")
                        .font(.footnote).foregroundStyle(.orange)
                }
            } else {
                Text(device.isPending ? "Waiting for approval" : device.status)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
        }
    }

    private func load() async {
        async let controlsResult = family.controls(childId: child.id)
        async let devicesResult = family.devices()
        switch await controlsResult {
        case .ok(let value): controls = value
        case .err(_, let message, _): error = message
        }
        switch await devicesResult {
        case .ok(let rows): devices = rows
        case .err(_, let message, _): error = message
        }
        dailyLimitText = child.dailyLimitMinutes.map(String.init) ?? ""
        locationSharing = child.locationSharing
        if locationSharing { await loadLocation() }
    }

    private func loadLocation() async {
        let result = await family.latestLocation(childId: child.id)
        locationLoaded = true
        switch result {
        case .ok(let point): lastLocation = point
        case .err(_, let message, _): error = message
        }
    }

    private func setLocked(_ on: Bool) {
        busy = true
        Task {
            let result = await family.setLocked(childId: child.id, on: on)
            busy = false
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func setBonus(minutes: Int?) {
        busy = true
        Task {
            let result = await family.setBonus(childId: child.id, minutes: minutes)
            busy = false
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func saveDailyLimit() {
        let trimmed = dailyLimitText.trimmingCharacters(in: .whitespaces)
        let minutes = trimmed.isEmpty ? nil : Int(trimmed)
        if !trimmed.isEmpty && minutes == nil {
            error = "Enter a whole number of minutes, or leave it blank."
            return
        }
        busy = true
        Task {
            let result = await family.setDailyLimit(childId: child.id, minutes: minutes)
            busy = false
            if case .err(_, let message, _) = result { error = message }
        }
    }

    private func setLocationSharing(_ on: Bool) {
        busy = true
        Task {
            let result = await family.setLocationSharing(childId: child.id, on: on)
            busy = false
            if case .err(_, let message, _) = result { error = message }
            if on { await loadLocation() }
        }
    }

    private func rename(_ device: DeviceRow, to name: String) {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return }
        busy = true
        Task {
            let result = await family.renameDevice(deviceId: device.id, name: trimmed)
            busy = false
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func revoke(_ device: DeviceRow) {
        busy = true
        Task {
            let result = await family.revoke(deviceId: device.id)
            busy = false
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func deleteChild() {
        deleting = true; deleteError = nil
        Task {
            let result = await family.deleteChild(child.id)
            deleting = false
            switch result {
            case .ok: onChildDeleted(); dismiss()
            case .err(_, let message, _): deleteError = message
            }
        }
    }
}
