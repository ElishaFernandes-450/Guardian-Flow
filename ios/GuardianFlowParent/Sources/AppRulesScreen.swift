import SwiftUI
import GFCore

/// Per-app rules for one child: block it, give it a daily minute limit, or leave it unlimited,
/// with today's time spent shown next to each app and a sort option. Mirrors Android's
/// `AppLimitsScreen` (the sort/filter menus and the "jump here from screen time" deep link are
/// left out — the core block/limit/allow/minutes behavior matches exactly).
struct AppRulesScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    let familyId: String
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var apps: [InstApp] = []
    @State private var rules: [String: AppRule] = [:]
    @State private var usage: [String: Int] = [:] // keyed by name, same as Android's secs() match
    @State private var error: String?
    @State private var loading = false
    @State private var sortByTime = false
    @State private var picked: InstApp?

    private var sortedApps: [InstApp] {
        if sortByTime {
            return apps.sorted { seconds(for: $0) > seconds(for: $1) }
        }
        return apps.sorted { $0.name.localizedCaseInsensitiveCompare($1.name) == .orderedAscending }
    }

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else if apps.isEmpty {
                Section {
                    Text("No apps yet. On the child's phone, open Guardian Flow Kids and refresh.")
                        .foregroundStyle(.secondary)
                }
            } else {
                Section {
                    Picker("Sort", selection: $sortByTime) {
                        Text("Name").tag(false)
                        Text("Time spent").tag(true)
                    }.pickerStyle(.segmented)
                }
                Section {
                    ForEach(sortedApps) { app in
                        Button { picked = app } label: {
                            row(for: app)
                        }
                    }
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("\(child.name)'s apps")
        .task { await load() }
        .sheet(item: $picked) { app in
            NavigationStack {
                AppRuleSheet(
                    app: app,
                    currentRule: rules[app.packageId],
                    onSave: { rule, minutes in setRule(app, rule: rule, minutes: minutes) }
                )
            }
        }
    }

    private func seconds(for app: InstApp) -> Int { usage[app.name] ?? 0 }

    @ViewBuilder private func row(for app: InstApp) -> some View {
        HStack {
            VStack(alignment: .leading) {
                Text(app.name).foregroundStyle(.primary)
                Text(durationText(seconds(for: app) / 60) + (noteText(for: app).map { " · \($0)" } ?? ""))
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Spacer()
        }
    }

    private func noteText(for app: InstApp) -> String? {
        guard let rule = rules[app.packageId] else { return nil }
        switch rule.rule {
        case "block": return "Blocked"
        case "limit": return "Limit \(durationText(rule.minutes ?? 0))"
        case "allow": return "Unlimited time"
        default: return nil
        }
    }

    private func durationText(_ minutes: Int) -> String {
        if minutes < 60 { return "\(minutes) min" }
        let h = minutes / 60, m = minutes % 60
        return m == 0 ? "\(h) hr" : "\(h) hr \(m) min"
    }

    private func load() async {
        loading = true
        async let appsResult = family.installedApps(childId: child.id)
        async let rulesResult = family.appRules(childId: child.id)
        async let usageResult = family.usageForDay(childId: child.id, day: Date())
        switch await appsResult {
        case .ok(let value): apps = value
        case .err(_, let message, _): error = message
        }
        switch await rulesResult {
        case .ok(let value): rules = Dictionary(uniqueKeysWithValues: value.map { ($0.packageId, $0) })
        case .err(_, let message, _): error = message
        }
        switch await usageResult {
        case .ok(let value): usage = Dictionary(value.map { ($0.name, $0.seconds) }, uniquingKeysWith: { a, _ in a })
        case .err: break // non-fatal: the list still works without today's usage numbers
        }
        loading = false
    }

    private func setRule(_ app: InstApp, rule: String?, minutes: Int?) {
        picked = nil
        Task {
            let result = await family.setAppRule(familyId: familyId, childId: child.id, app: app, rule: rule, minutes: minutes)
            switch result {
            case .ok:
                if let rule { rules[app.packageId] = AppRule(packageId: app.packageId, rule: rule, minutes: minutes) }
                else { rules[app.packageId] = nil }
            case .err(_, let message, _): error = message
            }
        }
    }
}

/// The picker sheet for one app: allowed or not, and if allowed, off/limited (with a free minutes
/// stepper, 5 to 1440) or unlimited. Mirrors Android's `FlSheet` content in `AppLimitsScreen`.
private struct AppRuleSheet: View {
    let app: InstApp
    let currentRule: AppRule?
    let onSave: (_ rule: String?, _ minutes: Int?) -> Void
    @Environment(\.dismiss) private var dismiss

    @State private var allowed: Bool
    @State private var mode: String // "off", "limit", "allow"
    @State private var minutes: Int

    init(app: InstApp, currentRule: AppRule?, onSave: @escaping (_ rule: String?, _ minutes: Int?) -> Void) {
        self.app = app; self.currentRule = currentRule; self.onSave = onSave
        _allowed = State(initialValue: currentRule?.rule != "block")
        _mode = State(initialValue: currentRule?.rule == "limit" ? "limit" : (currentRule?.rule == "allow" ? "allow" : "off"))
        _minutes = State(initialValue: min(max(currentRule?.minutes ?? 30, 5), 1440))
    }

    var body: some View {
        Form {
            Section {
                Toggle("Allowed", isOn: $allowed)
            }
            if allowed {
                Section {
                    Picker("", selection: $mode) {
                        Text("App limit off").tag("off")
                        Text("Set limit").tag("limit")
                        Text("Unlimited time").tag("allow")
                    }.pickerStyle(.inline).labelsHidden()
                    if mode == "off" {
                        Text("Device limits will still apply").font(.footnote).foregroundStyle(.secondary)
                    } else if mode == "limit" {
                        Stepper("\(minutes) min a day", value: $minutes, in: 5...1440, step: 5)
                    } else {
                        Text("Not stopped by the daily limit").font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
        }
        .navigationTitle(app.name)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
            ToolbarItem(placement: .confirmationAction) {
                Button("Save") {
                    let rule: String? = !allowed ? "block" : (mode == "limit" ? "limit" : (mode == "allow" ? "allow" : nil))
                    onSave(rule, mode == "limit" ? minutes : nil)
                }
            }
        }
    }
}
