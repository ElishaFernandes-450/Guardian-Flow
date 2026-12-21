import SwiftUI
import GFCore

/// Who else can manage this family, invites sent, and which devices/browsers are signed in.
/// Mirrors Android's family-members / invites / sessions screens.
struct FamilyAdminScreen: View {
    let client: SupabaseClient
    let familyId: String
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var members: [FamilyMember] = []
    @State private var invites: [InviteRow] = []
    @State private var sessions: [SessionRow] = []
    @State private var newInviteEmail = ""
    @State private var error: String?
    @State private var loading = false
    @State private var busy = false

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else {
                Section("Family members") {
                    ForEach(members) { member in
                        HStack {
                            VStack(alignment: .leading) {
                                Text(member.name ?? member.email)
                                Text(member.role.capitalized).font(.footnote).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if member.isMe {
                                Text("You").font(.footnote).foregroundStyle(.secondary)
                            }
                        }
                        .swipeActions(edge: .trailing) {
                            if !member.isMe {
                                Button("Remove", role: .destructive) { removeMember(member) }
                            }
                        }
                    }
                }

                Section("Invite someone") {
                    HStack {
                        TextField("Email", text: $newInviteEmail)
                            .keyboardType(.emailAddress)
                            .textInputAutocapitalization(.never)
                        Button("Invite") { sendInvite() }
                            .disabled(busy || newInviteEmail.trimmingCharacters(in: .whitespaces).isEmpty)
                    }
                    ForEach(invites) { invite in
                        VStack(alignment: .leading) {
                            Text(invite.email)
                            Text(invite.status.capitalized).font(.footnote).foregroundStyle(.secondary)
                        }
                        .swipeActions(edge: .trailing) {
                            Button("Cancel", role: .destructive) { cancelInvite(invite) }
                        }
                    }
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
        case .ok(let value): invites = value
        case .err(_, let message, _): error = message
        }
        switch await sessionsResult {
        case .ok(let value): sessions = value
        case .err(_, let message, _): error = message
        }
        loading = false
    }

    private func sendInvite() {
        busy = true
        Task {
            let result = await family.createInvite(email: newInviteEmail, role: "parent")
            busy = false
            switch result {
            case .ok: newInviteEmail = ""; await load()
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
