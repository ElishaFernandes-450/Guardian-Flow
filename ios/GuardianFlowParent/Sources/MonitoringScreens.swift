import SwiftUI
import UIKit
import GFCore

private let monDateFormatter: DateFormatter = { let f = DateFormatter(); f.dateStyle = .medium; f.timeStyle = .short; return f }()
private func whenTextGF(_ d: Date?) -> String { d.map { monDateFormatter.string(from: $0) } ?? "" }

private func riskColor(_ risk: String) -> Color {
    switch risk { case "high": return .red; case "medium": return .orange; default: return .secondary }
}

// ───────────────────────── Calls & messages ─────────────────────────

struct CallsMessagesScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    let familyId: String
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var controls: ChildControls?
    @State private var calls: [CallLogRow] = []
    @State private var sms: [SmsLogRow] = []
    @State private var full: [MessageLogRow] = []
    @State private var rules: [NumberRule] = []
    @State private var tab = 0 // 0 = calls, 1 = texts, 2 = full log
    @State private var loading = true
    @State private var error: String?
    @State private var addingNumber = false
    @State private var newNumber = ""
    @State private var newLabel = ""
    @State private var newAction = "block"

    var body: some View {
        List {
            Section {
                Text("You're monitoring \(child.name)").font(.headline)
                Text("Reads this phone's own call and text log - who and when, never a message's words or a call's audio by default.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section {
                Toggle("Monitor calls & messages", isOn: Binding(
                    get: { controls?.monitorCalls ?? false || (controls?.monitorMessages ?? false) },
                    set: { save(["monitor_calls_enabled": $0, "monitor_messages_enabled": $0]) }
                ))
                if let controls, controls.monitorCalls || controls.monitorMessages {
                    Toggle("Incoming calls", isOn: Binding(get: { controls.callsIncoming }, set: { save(["calls_incoming_enabled": $0]) }))
                    Toggle("Outgoing calls", isOn: Binding(get: { controls.callsOutgoing }, set: { save(["calls_outgoing_enabled": $0]) }))
                }
                Toggle("Record calls (best-effort)", isOn: Binding(get: { controls?.recordCalls ?? false }, set: { save(["record_calls_enabled": $0]) }))
                Text("Android itself blocks most apps from recording a call's audio since Android 10. This mostly catches both sides only when speakerphone is on - logged honestly on every recording.")
                    .font(.caption).foregroundStyle(.secondary)
            }
            Section("Allow or block numbers") {
                ForEach(rules) { rule in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(rule.label?.isEmpty == false ? rule.label! : rule.number)
                            Text((rule.label?.isEmpty == false ? rule.number + " · " : "") + (rule.action == "block" ? "Blocked" : "Allowed"))
                                .font(.caption).foregroundStyle(rule.action == "block" ? .red : .green)
                        }
                    }
                    .swipeActions {
                        Button("Remove", role: .destructive) { Task { _ = await family.removeNumberRule(id: rule.id); await loadRules() } }
                    }
                }
                Button("Add a number") { addingNumber = true }
            }
            Section {
                Picker("", selection: $tab) {
                    Text("Calls").tag(0); Text("Texts").tag(1); Text("Full log").tag(2)
                }.pickerStyle(.segmented)
            }
            if loading {
                Section { ProgressView() }
            } else if tab == 0 {
                Section {
                    if calls.isEmpty { Text("No calls logged yet.").foregroundStyle(.secondary) }
                    ForEach(calls) { row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row.number)
                            Text((row.direction == "missed" ? "Missed" : row.direction.capitalized) + (row.durationSec.map { " · \($0 / 60)m \($0 % 60)s" } ?? "") + " · " + whenTextGF(row.startedAt))
                                .font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            } else if tab == 1 {
                Section {
                    if sms.isEmpty { Text("No texts logged yet.").foregroundStyle(.secondary) }
                    ForEach(sms) { row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row.number)
                            Text(row.direction.capitalized + " · " + whenTextGF(row.sentAt)).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                }
            } else {
                Section {
                    Text("Every message and website visit this phone has read in a monitored app - not just what Smart Alerts flagged.")
                        .font(.footnote).foregroundStyle(.secondary)
                    if full.isEmpty { Text("Nothing logged yet. Turn on \"Monitor calls & messages\" above.").foregroundStyle(.secondary) }
                    ForEach(full) { row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row.appName).font(.subheadline)
                            Text(row.body).font(.footnote)
                            Text(whenTextGF(row.occurredAt)).font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                }
            }
            if let error { Section { Text(error).foregroundStyle(.red) } }
            Section { Text("Saved. The child's phone follows this within a few seconds while the Kids app is running.").font(.caption).foregroundStyle(.secondary) }
        }
        .navigationTitle("Calls & messages")
        .task { await loadAll() }
        .alert("Add a number", isPresented: $addingNumber) {
            TextField("Phone number", text: $newNumber)
            TextField("Name (optional)", text: $newLabel)
            Button("Block") { newAction = "block"; addNumber() }
            Button("Allow") { newAction = "allow"; addNumber() }
            Button("Cancel", role: .cancel) { newNumber = ""; newLabel = "" }
        }
    }

    private func save(_ patch: [String: Any]) {
        Task {
            let r = await family.updateControls(childId: child.id, patch: patch)
            if case .err(_, let message, _) = r { error = message } else { error = nil; await loadControls() }
        }
    }

    private func addNumber() {
        let n = newNumber.trimmingCharacters(in: .whitespaces)
        guard !n.isEmpty else { return }
        Task {
            _ = await family.addNumberRule(familyId: familyId, childId: child.id, number: n, label: newLabel.isEmpty ? nil : newLabel, action: newAction)
            newNumber = ""; newLabel = ""
            await loadRules()
        }
    }

    private func loadControls() async {
        if case .ok(let value) = await family.controls(childId: child.id) { controls = value }
    }
    private func loadRules() async {
        if case .ok(let value) = await family.numberRules(childId: child.id) { rules = value }
    }
    private func loadAll() async {
        loading = true
        await loadControls()
        await loadRules()
        switch await family.callLog(childId: child.id) {
        case .ok(let value): calls = value
        case .err(_, let message, _): error = message
        }
        switch await family.smsLog(childId: child.id) {
        case .ok(let value): sms = value
        case .err(_, let message, _): error = message
        }
        switch await family.messageLog(childId: child.id) {
        case .ok(let value): full = value
        case .err(_, let message, _): error = message
        }
        loading = false
    }
}

// ───────────────────────── Smart alerts ─────────────────────────

struct SmartAlertsScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var controls: ChildControls?
    @State private var rows: [ContentAlertRow] = []
    @State private var loading = true
    @State private var error: String?
    @State private var open: ContentAlertRow?
    @State private var openImage: UIImage?
    @State private var openError: String?

    var body: some View {
        List {
            Section {
                Text("Free, keyword-based - not real AI").font(.headline)
                Text("Reads on-screen text in chat, social and AI apps and flags a fixed list of words across self-harm, sexual, drugs, weapons, bullying, illegal-activity and stranger-danger categories. It cannot understand tone or sarcasm, so it will miss things said in a roundabout way and can flag innocent messages too.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section {
                Toggle("Smart alerts", isOn: Binding(get: { controls?.smartAlerts ?? false }, set: { on in
                    Task {
                        let r = await family.updateControls(childId: child.id, patch: ["smart_alerts_enabled": on])
                        if case .err(_, let m, _) = r { error = m } else { if case .ok(let v) = await family.controls(childId: child.id) { controls = v } }
                    }
                }))
            }
            if loading {
                Section { ProgressView() }
            } else if rows.isEmpty {
                Section { Text("Nothing flagged yet.").foregroundStyle(.secondary) }
            } else {
                Section {
                    ForEach(rows) { a in
                        Button {
                            open = a; openImage = nil; openError = nil
                            Task {
                                guard let path = a.screenshotPath else { openError = "No screengrab was saved for this alert."; return }
                                switch await family.alertScreenshot(path: path) {
                                case .ok(let data): openImage = UIImage(data: data)
                                case .err(_, let m, _): openError = m
                                }
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text("\(a.risk.capitalized) · \(a.category)").font(.caption).foregroundStyle(riskColor(a.risk))
                                Text(a.appName).font(.subheadline)
                                if !a.snippet.isEmpty { Text(a.snippet).font(.footnote).foregroundStyle(.secondary).lineLimit(3) }
                                Text(whenTextGF(a.createdAt)).font(.caption2).foregroundStyle(.secondary)
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            if let error { Section { Text(error).foregroundStyle(.red) } }
            Section { Text("Saved. The child's phone follows this within a few seconds while the Kids app is running.").font(.caption).foregroundStyle(.secondary) }
        }
        .navigationTitle("Smart alerts")
        .task { await loadAll() }
        .sheet(item: $open) { a in
            NavigationView {
                ScrollView {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("\(a.risk.capitalized) · \(a.category)").font(.headline).foregroundStyle(riskColor(a.risk))
                        if !a.snippet.isEmpty { Text(a.snippet) }
                        if let openImage { Image(uiImage: openImage).resizable().scaledToFit().cornerRadius(10) }
                        else if let openError { Text(openError).foregroundStyle(.secondary) }
                        else { ProgressView("Loading screengrab…") }
                    }.padding()
                }
                .navigationTitle(a.appName)
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Close") { open = nil } } }
            }
        }
    }

    private func loadAll() async {
        loading = true
        if case .ok(let value) = await family.controls(childId: child.id) { controls = value }
        switch await family.contentAlerts(childId: child.id) {
        case .ok(let value): rows = value
        case .err(_, let message, _): error = message
        }
        loading = false
    }
}

// ───────────────────────── Call recordings ─────────────────────────

struct CallRecordingsScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var controls: ChildControls?
    @State private var rows: [CallRecordingRow] = []
    @State private var loading = true
    @State private var error: String?
    @State private var shareURL: URL?

    var body: some View {
        List {
            Section {
                Text("Best-effort only").font(.headline)
                Text("Android itself has blocked ordinary apps from recording a call's own audio path since Android 10, on most phones. Each recording below is noted honestly: it usually only captures both sides clearly when the phone was on speaker at the time.")
                    .font(.footnote).foregroundStyle(.secondary)
                if let controls, !controls.recordCalls {
                    Text("Record calls is currently off. Turn it on from Calls & messages.").font(.footnote).foregroundStyle(.secondary)
                }
            }
            if loading {
                Section { ProgressView() }
            } else if rows.isEmpty {
                Section { Text("No recordings yet.").foregroundStyle(.secondary) }
            } else {
                Section {
                    ForEach(rows) { r in
                        Button {
                            Task {
                                switch await family.recordingAudio(path: r.audioPath) {
                                case .ok(let data):
                                    let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(r.id).m4a")
                                    try? data.write(to: url)
                                    shareURL = url
                                case .err(_, let m, _): error = m
                                }
                            }
                        } label: {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(r.number ?? "Unknown number")
                                Text(whenTextGF(r.startedAt) + (r.durationSec.map { " · \($0 / 60)m \($0 % 60)s" } ?? ""))
                                    .font(.caption).foregroundStyle(.secondary)
                                if let note = r.note { Text(note).font(.caption2).foregroundStyle(.secondary) }
                            }
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            if let error { Section { Text(error).foregroundStyle(.red) } }
        }
        .navigationTitle("Call recordings")
        .task { await loadAll() }
        .sheet(item: Binding(get: { shareURL.map { IdentifiableURL(url: $0) } }, set: { shareURL = $0?.url })) { wrapped in
            ActivityShareSheet(items: [wrapped.url])
        }
    }

    private func loadAll() async {
        loading = true
        if case .ok(let value) = await family.controls(childId: child.id) { controls = value }
        switch await family.callRecordings(childId: child.id) {
        case .ok(let value): rows = value
        case .err(_, let message, _): error = message
        }
        loading = false
    }
}

private struct IdentifiableURL: Identifiable { let url: URL; var id: String { url.absoluteString } }
