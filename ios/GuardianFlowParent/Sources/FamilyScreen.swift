import SwiftUI
import UIKit
import GFCore

/// The Parent app's real home screen once signed in: the family's children, adding one, adding a
/// phone for one, and every control screen Android ships for a child (limits, schedules,
/// location, live screen) plus account-level settings (security, family members, data export,
/// deleting the account). Mirrors Android's FamilyScreens.kt + AddPhone.kt + the Settings tab of
/// HomeScreens.kt.
struct FamilyScreen: View {
    let client: SupabaseClient
    let onSignedOut: () -> Void
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var me: Me?
    @State private var children: [ChildRow] = []
    @State private var loadError: String?
    @State private var creatingFamily = false
    @State private var newFamilyName = ""
    @State private var inviteCode = ""
    @State private var joiningFamily = false
    @State private var newChildName = ""
    @State private var addingChild = false

    @State private var showNotices = false
    @State private var notices: [Notice] = []
    @State private var noticesLoading = false
    @State private var exportAsk = false
    @State private var exportBusy = false
    @State private var exportMessage: String?
    @State private var exportURL: URL?
    @State private var showExportSheet = false
    @State private var deleteAccountAsk = false
    @State private var deleteAccountEmail = ""
    @State private var deleteAccountBusy = false
    @State private var deleteAccountError: String?

    var body: some View {
        List {
            if let me, me.familyId == nil {
                Section("Name your family") {
                    Text("This is the group your children's phones will join. You can use any name.")
                        .foregroundStyle(.secondary)
                    TextField("Family name (e.g. The Smith family)", text: $newFamilyName)
                        .onChange(of: newFamilyName) { _ in newFamilyName = String(newFamilyName.prefix(60)) }
                    Button(creatingFamily ? "Please wait…" : "Create family") { createFamily() }
                        .disabled(creatingFamily || newFamilyName.trimmingCharacters(in: .whitespaces).isEmpty)
                }
                Section("Were you invited by another parent?") {
                    Text("Sign in with the email they invited, then paste the invite code here.")
                        .foregroundStyle(.secondary)
                    TextField("I have an invite code", text: $inviteCode)
                        .onChange(of: inviteCode) { _ in inviteCode = String(inviteCode.filter { !$0.isWhitespace }.prefix(200)) }
                        .autocorrectionDisabled().textInputAutocapitalization(.never)
                    Button(joiningFamily ? "Please wait…" : "Join with this code") { joinFamily() }
                        .disabled(joiningFamily || inviteCode.count < 20)
                }
                Section { Button("Check again") { Task { await load() } } }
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
                if let me {
                    VStack(alignment: .leading) {
                        Text(me.email ?? "Signed in")
                        Text([me.familyName, me.role].compactMap { $0 }.joined(separator: " · "))
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
                NavigationLink {
                    SecurityScreen(client: client, familyId: me?.familyId, onSignedOut: { Task { _ = await client.signOut() }; onSignedOut() })
                } label: {
                    VStack(alignment: .leading) {
                        Text("Security")
                        Text("Screen lock, fingerprint, PIN, two-step login and signed-in phones")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
                NavigationLink {
                    FamilyAdminScreen(client: client, familyId: me?.familyId ?? "", myRole: me?.role)
                } label: {
                    VStack(alignment: .leading) {
                        Text("Parents and guardians")
                        Text("Invite another parent, change roles, remove someone")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }

            Section {
                Button {
                    exportAsk = true
                } label: {
                    VStack(alignment: .leading) {
                        Text("Download my family's data")
                        Text("One file with your children, phones, rules and activity")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
                if let exportMessage { Text(exportMessage).foregroundStyle(.secondary).font(.footnote) }
                Button("Refresh now") { Task { await load() } }
                VStack(alignment: .leading) {
                    Text("About this version")
                    Text("\(appVersionString()) · server \(supabaseServerHost())")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }

            Section {
                VStack(alignment: .leading) {
                    Text("Privacy promise")
                    Text("Children are always told what you can see. Nothing is hidden from them.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                VStack(alignment: .leading) {
                    Text("Honest limits")
                    Text("No app can promise to be unbreakable. It works differently on different phones.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
            }

            Section {
                Button("Sign out", role: .destructive) {
                    Task { _ = await client.signOut() }
                    onSignedOut()
                }
                Button("Delete my account", role: .destructive) {
                    deleteAccountEmail = ""; deleteAccountError = nil; deleteAccountAsk = true
                }
            }
        }
        .navigationTitle("Guardian Flow")
        .toolbar {
            ToolbarItem(placement: .navigationBarTrailing) {
                Button {
                    showNotices = true
                    Task { await loadNotices() }
                } label: {
                    Image(systemName: "bell")
                }
            }
        }
        .task { await load() }
        .navigationDestination(for: ChildRow.self) { child in
            ChildDetailScreen(client: client, child: child, familyId: me?.familyId ?? "", onChildDeleted: { Task { await load() } })
        }
        .sheet(isPresented: $showNotices) {
            NavigationStack {
                List {
                    if noticesLoading {
                        ProgressView()
                    } else if notices.isEmpty {
                        Text("You're all caught up. No notifications.").foregroundStyle(.secondary)
                    } else {
                        ForEach(notices) { notice in
                            VStack(alignment: .leading, spacing: 2) {
                                Text(notice.title).fontWeight(.semibold)
                                if !notice.body.isEmpty { Text(notice.body) }
                                Text(agoTextGF(notice.createdAt)).font(.caption).foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .navigationTitle("Alerts")
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) { Button("Close") { showNotices = false } }
                    ToolbarItem(placement: .cancellationAction) { Button("Refresh") { Task { await loadNotices() } } }
                }
            }
        }
        .alert("Download your family's data?", isPresented: $exportAsk) {
            Button("Cancel", role: .cancel) {}
            Button(exportBusy ? "Please wait…" : "Make the file") { buildExport() }
        } message: {
            Text("This makes one file with your family's information, including where your child's phone was. Only share it with people you trust. It does not include passwords or pairing codes.")
        }
        .sheet(isPresented: $showExportSheet) {
            if let exportURL { ActivityShareSheet(items: [exportURL]) }
        }
        .alert("Delete your account?", isPresented: $deleteAccountAsk) {
            TextField("Your email", text: $deleteAccountEmail)
            Button("Cancel", role: .cancel) {}
            Button(deleteAccountBusy ? "Deleting…" : "Delete forever", role: .destructive) { deleteAccount() }
                .disabled(deleteAccountBusy || deleteAccountEmail.trimmingCharacters(in: .whitespaces).isEmpty)
        } message: {
            Text("This permanently deletes your account, your family, your children and their records. It cannot be undone. Type your email to confirm." + (deleteAccountError.map { "\n\n\($0)" } ?? ""))
        }
    }

    private func loadNotices() async {
        noticesLoading = true
        let result = await family.notices()
        noticesLoading = false
        if case .ok(let value) = result { notices = value }
    }

    private func buildExport() {
        exportBusy = true; exportMessage = "Collecting…"
        Task {
            let json = await FamilyExport.build(client: client, me: me)
            do {
                let dir = FileManager.default.temporaryDirectory.appendingPathComponent("guardian-flow-export", isDirectory: true)
                try? FileManager.default.removeItem(at: dir)
                try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
                let url = dir.appendingPathComponent("guardian-flow-data.json")
                try json.write(to: url, atomically: true, encoding: .utf8)
                exportURL = url
                exportMessage = "Your file is ready."
                showExportSheet = true
            } catch {
                exportMessage = "Could not make the file. Please try again."
            }
            exportBusy = false
        }
    }

    private func deleteAccount() {
        deleteAccountBusy = true; deleteAccountError = nil
        Task {
            let result = await family.deleteAccount(confirmEmail: deleteAccountEmail)
            deleteAccountBusy = false
            switch result {
            case .ok: deleteAccountAsk = false; _ = await client.signOut(scope: "local"); onSignedOut()
            case .err(_, let message, _): deleteAccountError = message; deleteAccountAsk = true
            }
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
        creatingFamily = true; loadError = nil
        Task {
            let result = await family.createFamily(name: newFamilyName)
            creatingFamily = false
            switch result {
            case .ok: await load()
            case .err(_, let message, _): loadError = message
            }
        }
    }

    private func joinFamily() {
        joiningFamily = true; loadError = nil
        Task {
            let result = await family.acceptInvite(token: inviteCode)
            joiningFamily = false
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
