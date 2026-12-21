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
