import SwiftUI
import GFCore

/// The Parent app's real home screen once signed in: shows the family's children, lets you add
/// one, and lets you add a phone for one (generate a code, show it, wait for the child's phone to
/// redeem it, then approve with the PIN). A starting skeleton of Android's FamilyScreens.kt +
/// AddPhone.kt — none of the control screens (limits, schedules, location, live screen, lock)
/// are ported yet.
struct FamilyScreen: View {
    let client: SupabaseClient
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var me: Me?
    @State private var children: [ChildRow] = []
    @State private var loadError: String?
    @State private var creatingFamily = false
    @State private var newChildName = ""
    @State private var addingChild = false

    var body: some View {
        List {
            if let me, me.familyId == nil {
                Section {
                    Text("Start by creating your family.")
                        .foregroundStyle(.secondary)
                    Button(creatingFamily ? "Creating…" : "Create family") {
                        createFamily()
                    }
                    .disabled(creatingFamily)
                }
            } else {
                Section("Children") {
                    if children.isEmpty {
                        Text("No children added yet.").foregroundStyle(.secondary)
                    }
                    ForEach(children) { child in
                        NavigationLink(value: child) {
                            VStack(alignment: .leading) {
                                Text(child.name)
                                Text(child.dailyLimitMinutes.map { "\($0) min a day" } ?? "No daily limit set")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                Section("Add a child") {
                    TextField("Child's name", text: $newChildName)
                    Button(addingChild ? "Adding…" : "Add child") {
                        addChild()
                    }
                    .disabled(addingChild || newChildName.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }

            if let loadError {
                Section { Text(loadError).foregroundStyle(.red) }
            }

            Section {
                NavigationLink("Family & account") {
                    FamilyAdminScreen(client: client, familyId: me?.familyId ?? "")
                }
                NavigationLink("Security") {
                    SecurityScreen(client: client, familyId: me?.familyId, onSignedOut: { Task { _ = await client.signOut() } })
                }
                Button("Sign out", role: .destructive) {
                    Task { _ = await client.signOut() }
                }
            }
        }
        .navigationTitle("Guardian Flow")
        .task { await load() }
        .navigationDestination(for: ChildRow.self) { child in
            ChildDetailScreen(client: client, child: child, familyId: me?.familyId ?? "")
        }
    }

    private func load() async {
        let meResult = await family.me()
        if case .ok(let value) = meResult { me = value }
        if case .err(_, let message, _) = meResult { loadError = message }
        guard me?.familyId != nil else { return }
        let childrenResult = await family.children()
        switch childrenResult {
        case .ok(let rows): children = rows
        case .err(_, let message, _): loadError = message
        }
    }

    private func createFamily() {
        creatingFamily = true
        Task {
            let result = await family.createFamily(name: "My Family")
            creatingFamily = false
            switch result {
            case .ok: await load()
            case .err(_, let message, _): loadError = message
            }
        }
    }

    private func addChild() {
        guard let familyId = me?.familyId else { return }
        addingChild = true
        Task {
            let result = await family.addChild(familyId: familyId, name: newChildName)
            addingChild = false
            switch result {
            case .ok(let row):
                children.append(row)
                newChildName = ""
            case .err(_, let message, _):
                loadError = message
            }
        }
    }
}

/// Generates a pairing code for one child, shows it (and its countdown), waits for the child's
/// phone to redeem it, then lets the parent type the PIN the child's screen shows to finish
/// approving it. Mirrors Android's AddPhone.kt flow.
struct AddPhoneScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    @Environment(\.dismiss) private var dismiss
    private var family: ParentFamily { ParentFamily(client: client) }

    private enum Stage: Equatable {
        case creatingCode
        case showingCode(code: String)
        case childFound(deviceId: String)
        case approving(deviceId: String)
        case done
        case failed(message: String)
    }

    @State private var stage: Stage = .creatingCode
    @State private var pin = ""
    @State private var pollTask: Task<Void, Never>?

    var body: some View {
        VStack(spacing: 20) {
            switch stage {
            case .creatingCode:
                ProgressView("Creating a code…")
            case .showingCode(let code):
                Text("On \(child.name)'s phone").foregroundStyle(.secondary)
                Text(PairingRules.prettyCode(code))
                    .font(.system(size: 36, weight: .bold, design: .monospaced))
                Text("Open Guardian Flow Kids there and type this code. This page will update once it's entered.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 24)
            case .childFound(let deviceId), .approving(let deviceId):
                Text("\(child.name)'s phone entered the code.").foregroundStyle(.secondary)
                Text("To finish, type the number shown on that phone.")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 24)
                TextField("PIN from child's phone", text: $pin)
                    .keyboardType(.numberPad)
                    .multilineTextAlignment(.center)
                    .font(.title3.monospaced())
                    .padding()
                    .background(.quaternary, in: RoundedRectangle(cornerRadius: 12))
                    .padding(.horizontal, 24)
                Button(stage == .approving(deviceId: deviceId) ? "Approving…" : "Approve this phone") {
                    approve(deviceId: deviceId)
                }
                .buttonStyle(.borderedProminent)
                .disabled(pin.count < 4 || stage == .approving(deviceId: deviceId))
            case .done:
                Image(systemName: "checkmark.circle.fill").font(.system(size: 48)).foregroundStyle(.green)
                Text("\(child.name)'s phone is linked.")
                Button("Done") { dismiss() }.buttonStyle(.borderedProminent)
            case .failed(let message):
                Text(message).foregroundStyle(.red).multilineTextAlignment(.center).padding(.horizontal, 24)
                Button("Close") { dismiss() }
            }
        }
        .padding()
        .navigationTitle("Add a phone")
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("Cancel") { dismiss() }
            }
        }
        .task { await createCodeAndPoll() }
        .onDisappear { pollTask?.cancel() }
    }

    private func createCodeAndPoll() async {
        let result = await family.createCode(childId: child.id)
        switch result {
        case .ok(let newCode):
            stage = .showingCode(code: newCode.code)
            startPolling()
        case .err(_, let message, _):
            stage = .failed(message: message)
        }
    }

    private func startPolling() {
        pollTask?.cancel()
        pollTask = Task {
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 3_000_000_000)
                if Task.isCancelled { return }
                let result = await family.devices()
                guard case .ok(let rows) = result else { continue }
                if let pending = rows.first(where: { $0.childId == child.id && $0.isPending && !$0.approved }) {
                    stage = .childFound(deviceId: pending.id)
                    return
                }
            }
        }
    }

    private func approve(deviceId: String) {
        stage = .approving(deviceId: deviceId)
        Task {
            let result = await family.approve(deviceId: deviceId, pin: pin)
            switch result {
            case .ok(let approval):
                if approval.ok {
                    stage = .done
                } else {
                    stage = .failed(message: approval.attemptsLeft.map { "That PIN wasn't right. \($0) tries left." } ?? "That PIN wasn't right.")
                }
            case .err(_, let message, _):
                stage = .failed(message: message)
            }
        }
    }
}
