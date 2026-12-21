import SwiftUI
import UIKit
import GFCore

/// Who else can manage this family, invites sent, and which devices/browsers are signed in.
/// Mirrors Android's family-members / invites / sessions screens — including showing the invite
/// code after it's made (Android's "Invite ready" dialog), without which the person invited would
/// have no way to actually join.
struct FamilyAdminScreen: View {
    let client: SupabaseClient
    let familyId: String
    var myRole: String?
    private var family: ParentFamily { ParentFamily(client: client) }
    private var isAdmin: Bool { myRole == "admin" }

    @State private var members: [FamilyMember] = []
    @State private var invites: [InviteRow] = []
    @State private var sessions: [SessionRow] = []
    @State private var newInviteEmail = ""
    @State private var newInviteRole = "parent"
    @State private var error: String?
    @State private var loading = false
    @State private var busy = false
    @State private var createdInvite: NewInvite?
    @State private var showCreatedInvite = false
    @State private var createdInviteEmail = ""
    @State private var removingMember: FamilyMember?
    @State private var masterStatus: MasterCodeStatus?
    @State private var showMasterCodeSheet = false
    @State private var confirmClearMaster = false

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else {
                Section("Family members") {
                    ForEach(members) { member in
                        HStack {
                            VStack(alignment: .leading) {
                                Text((member.name?.isEmpty == false ? member.name! : member.email) + (member.isMe ? " (you)" : ""))
                                Text((member.role == "admin" ? "Admin" : "Parent") + " · " + member.email)
                                    .font(.footnote).foregroundStyle(.secondary)
                            }
                            Spacer()
                        }
                        .swipeActions(edge: .trailing) {
                            if isAdmin && !member.isMe {
                                Button("Remove", role: .destructive) { removingMember = member }
                                Button(member.role == "admin" ? "Make parent" : "Make admin") { toggleRole(member) }
                                    .tint(.blue)
                            }
                        }
                    }
                }

                Section("Waiting to join") {
                    if invites.isEmpty {
                        Text("No pending invites.").foregroundStyle(.secondary)
                    }
                    ForEach(invites) { invite in
                        VStack(alignment: .leading) {
                            Text(invite.email)
                            Text((invite.role == "admin" ? "Admin" : "Parent") + " · \(invite.status)")
                                .font(.footnote).foregroundStyle(.secondary)
                        }
                        .swipeActions(edge: .trailing) {
                            if isAdmin {
                                Button("Cancel", role: .destructive) { cancelInvite(invite) }
                            }
                        }
                    }
                }

                if isAdmin {
                    Section("Invite a parent or guardian") {
                        TextField("Their email", text: $newInviteEmail)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                        Picker("Role", selection: $newInviteRole) {
                            Text("Parent").tag("parent")
                            Text("Admin").tag("admin")
                        }.pickerStyle(.segmented)
                        Text(newInviteRole == "admin" ? "An admin can also invite and remove parents." : "A parent can manage the children's controls.")
                            .font(.footnote).foregroundStyle(.secondary)
                        Button(busy ? "Please wait…" : "Make invite") { sendInvite() }
                            .disabled(busy || !newInviteEmail.contains("@"))
                    }
                    Text("A person you invite must create their own account with the same email, confirm it, then choose \"I have an invite code\" in the Parents app. Only invite people you trust. They will be able to see and change your children's controls.")
                        .font(.footnote).foregroundStyle(.secondary)
                } else {
                    Text("Only an admin can invite or remove parents.").foregroundStyle(.secondary)
                }

                Section {
                    NavigationLink("Phone-unlock recovery") {
                        RecoveryScreen(client: client, familyId: familyId)
                    }
                }

                if isAdmin {
                    Section("Master unlock code") {
                        if let masterStatus, masterStatus.isSet {
                            Text("A master code is set.").font(.headline)
                            Text("Works on any of your children's phones, same as a parent access code - unlocks for \(masterStatus.minutes) minutes each time you type it. It does not expire or get used up; only changing or clearing it does.")
                                .font(.footnote).foregroundStyle(.secondary)
                            Button("Change it") { showMasterCodeSheet = true }
                            Button("Turn off", role: .destructive) { confirmClearMaster = true }
                        } else {
                            Text("No master code set.").font(.headline)
                            Text("A single code you choose that works on any of your children's phones, so you don't need to make a new one for each child. Keep it to yourself - it unlocks the phone the same as the child typing it themselves.")
                                .font(.footnote).foregroundStyle(.secondary)
                            Button("Set a master code") { showMasterCodeSheet = true }
                        }
                    }
                }

                Section("Signed in") {
                    ForEach(sessions) { session in
                        HStack {
                            VStack(alignment: .leading) {
                                Text(session.device)
                                if session.isCurrent {
                                    Text("This device").font(.footnote).foregroundStyle(.secondary)
                                }
                            }
                            Spacer()
                        }
                        .swipeActions(edge: .trailing) {
                            if !session.isCurrent {
                                Button("Sign out", role: .destructive) { revokeSession(session) }
                            }
                        }
                    }
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("Parents and guardians")
        .task { await load() }
        .alert("Remove \(removingMember?.name ?? removingMember?.email ?? "this person")?", isPresented: Binding(
            get: { removingMember != nil }, set: { if !$0 { removingMember = nil } }
        )) {
            Button("Cancel", role: .cancel) { removingMember = nil }
            Button("Remove", role: .destructive) {
                if let m = removingMember { removeMember(m) }
                removingMember = nil
            }
        } message: {
            Text("They will no longer be able to see or change your family's controls.")
        }
        .sheet(isPresented: $showCreatedInvite) {
            if let invite = createdInvite {
                NavigationStack {
                    VStack(alignment: .leading, spacing: 16) {
                        Text("Send this code to \(createdInviteEmail). It works once and expires in 7 days. Anyone who has it AND signs in with that email can join, so send it privately.")
                        Text(chunked(invite.token))
                            .font(.system(.body, design: .monospaced))
                            .textSelection(.enabled)
                        Button("Copy code") { UIPasteboard.general.string = invite.token }
                        ShareLink(item: "Guardian Flow invite code for \(createdInviteEmail):\n\(invite.token)\n\nSign in with that email in Guardian Flow Parents, then choose \"I have an invite code\".") {
                            Text("Share")
                        }
                    }
                    .padding()
                    .navigationTitle("Invite ready")
                    .toolbar {
                        ToolbarItem(placement: .confirmationAction) { Button("Done") { showCreatedInvite = false } }
                    }
                }
            }
        }
        .alert("Turn off the master code?", isPresented: $confirmClearMaster) {
            Button("Cancel", role: .cancel) {}
            Button("Turn off", role: .destructive) { clearMasterCode() }
        } message: {
            Text("It will stop working on every child's phone right away. Per-child access codes are not affected.")
        }
        .sheet(isPresented: $showMasterCodeSheet) {
            MasterCodeSheet(initialMinutes: masterStatus?.minutes ?? 60) { code, minutes in
                await saveMasterCode(code: code, minutes: minutes)
            }
        }
    }

    private func saveMasterCode(code: String, minutes: Int) async -> String? {
        let result = await family.setMasterCode(familyId: familyId, code: code, minutes: minutes)
        switch result {
        case .ok:
            switch await family.masterCodeStatus(familyId: familyId) {
            case .ok(let value): masterStatus = value
            case .err: break
            }
            return nil
        case .err(_, let message, _): return message
        }
    }

    private func clearMasterCode() {
        Task {
            let result = await family.clearMasterCode(familyId: familyId)
            switch result {
            case .ok:
                switch await family.masterCodeStatus(familyId: familyId) {
                case .ok(let value): masterStatus = value
                case .err: break
                }
            case .err(_, let message, _): error = message
            }
        }
    }

    private func chunked(_ s: String) -> String {
        var out: [String] = []
        var rest = Substring(s)
        while !rest.isEmpty {
            out.append(String(rest.prefix(8)))
            rest = rest.dropFirst(min(8, rest.count))
        }
        return out.joined(separator: " ")
    }

    private func load() async {
        loading = true
        async let membersResult = family.familyMembers()
        async let invitesResult = family.familyInvites()
        async let sessionsResult = family.sessions()
        switch await membersResult {
        case .ok(let value): members = value
        case .err(_, let message, _): error = message
        }
        switch await invitesResult {
        case .ok(let value): invites = value.filter { $0.status == "pending" }
        case .err(_, let message, _): error = message
        }
        switch await sessionsResult {
        case .ok(let value): sessions = value
        case .err(_, let message, _): error = message
        }
        if isAdmin {
            switch await family.masterCodeStatus(familyId: familyId) {
            case .ok(let value): masterStatus = value
            case .err(_, let message, _): error = message
            }
        }
        loading = false
    }

    private func sendInvite() {
        busy = true; error = nil
        let email = newInviteEmail.trimmingCharacters(in: .whitespaces)
        Task {
            let result = await family.createInvite(email: email, role: newInviteRole)
            busy = false
            switch result {
            case .ok(let invite):
                createdInvite = invite
                createdInviteEmail = email
                showCreatedInvite = true
                newInviteEmail = ""
                await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func cancelInvite(_ invite: InviteRow) {
        Task {
            let result = await family.revokeInvite(id: invite.id)
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func removeMember(_ member: FamilyMember) {
        Task {
            let result = await family.removeMember(userId: member.userId)
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func toggleRole(_ member: FamilyMember) {
        Task {
            let result = await family.setMemberRole(userId: member.userId, role: member.role == "admin" ? "parent" : "admin")
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }

    private func revokeSession(_ session: SessionRow) {
        Task {
            let result = await family.revokeSession(id: session.id)
            switch result {
            case .ok: await load()
            case .err(_, let message, _): error = message
            }
        }
    }
}

/// The "set/change the master code" form, shown as a sheet. `onSave` returns an error message, or
/// nil on success (in which case the sheet closes itself).
private struct MasterCodeSheet: View {
    let initialMinutes: Int
    let onSave: (String, Int) async -> String?
    @Environment(\.dismiss) private var dismiss

    @State private var code = ""
    @State private var minutes: Int
    @State private var error: String?
    @State private var busy = false

    init(initialMinutes: Int, onSave: @escaping (String, Int) async -> String?) {
        self.initialMinutes = initialMinutes
        self.onSave = onSave
        _minutes = State(initialValue: initialMinutes)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("At least 6 digits", text: $code)
                        .keyboardType(.numberPad)
                        .onChange(of: code) { newValue in code = String(newValue.filter(\.isNumber).prefix(10)) }
                }
                Section("Unlocks for this many minutes each time") {
                    Picker("Minutes", selection: $minutes) {
                        Text("60").tag(60); Text("240").tag(240); Text("720").tag(720)
                    }.pickerStyle(.segmented)
                }
                Section {
                    Text("Pick something only you will remember or write down somewhere private - anyone who learns it can unlock any of your children's phones.")
                        .font(.footnote).foregroundStyle(.secondary)
                }
                if let error { Section { Text(error).foregroundStyle(.red) } }
            }
            .navigationTitle("Master unlock code")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(busy ? "Please wait…" : "Save") {
                        busy = true
                        Task {
                            let result = await onSave(code, minutes)
                            busy = false
                            if let result { error = result } else { dismiss() }
                        }
                    }
                    .disabled(code.count < 6 || busy)
                }
            }
        }
    }
}
