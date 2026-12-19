import SwiftUI
import GFCore

/// Per-app rules for one child: block it, give it a daily minute limit, or leave it unlimited.
/// Mirrors Android's app-rules screen.
struct AppRulesScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    let familyId: String
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var apps: [InstApp] = []
    @State private var rules: [String: AppRule] = [:]
    @State private var error: String?
    @State private var loading = false
    @State private var busyPackageId: String?

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else if apps.isEmpty {
                Section { Text("No apps reported yet.").foregroundStyle(.secondary) }
            } else {
                Section {
                    ForEach(apps) { app in
                        AppRuleRow(
                            app: app,
                            rule: rules[app.packageId],
                            busy: busyPackageId == app.packageId,
                            onPick: { rule, minutes in setRule(app, rule: rule, minutes: minutes) }
                        )
                    }
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("\(child.name)'s apps")
        .task { await load() }
    }

    private func load() async {
        loading = true
        async let appsResult = family.installedApps(childId: child.id)
        async let rulesResult = family.appRules(childId: child.id)
        switch await appsResult {
        case .ok(let value): apps = value
        case .err(_, let message, _): error = message
        }
        switch await rulesResult {
        case .ok(let value): rules = Dictionary(uniqueKeysWithValues: value.map { ($0.packageId, $0) })
        case .err(_, let message, _): error = message
        }
        loading = false
    }

    private func setRule(_ app: InstApp, rule: String?, minutes: Int?) {
        busyPackageId = app.packageId
        Task {
            let result = await family.setAppRule(familyId: familyId, childId: child.id, app: app, rule: rule, minutes: minutes)
            busyPackageId = nil
            switch result {
            case .ok:
                if let rule { rules[app.packageId] = AppRule(packageId: app.packageId, rule: rule, minutes: minutes) }
                else { rules[app.packageId] = nil }
            case .err(_, let message, _): error = message
            }
        }
    }
}

private struct AppRuleRow: View {
    let app: InstApp
    let rule: AppRule?
    let busy: Bool
    let onPick: (_ rule: String?, _ minutes: Int?) -> Void

    var body: some View {
        HStack {
            VStack(alignment: .leading) {
                Text(app.name)
                if let rule, rule.rule == "limit", let minutes = rule.minutes {
                    Text("Limited to \(minutes) min/day").font(.footnote).foregroundStyle(.secondary)
                } else if let rule {
                    Text(rule.rule.capitalized).font(.footnote).foregroundStyle(.secondary)
                }
            }
            Spacer()
            if busy {
                ProgressView()
            } else {
                Menu {
                    Button("Allow") { onPick("allow", nil) }
                    Button("Limit to 30 min/day") { onPick("limit", 30) }
                    Button("Limit to 60 min/day") { onPick("limit", 60) }
                    Button("Block", role: .destructive) { onPick("block", nil) }
                    if rule != nil {
                        Button("Remove rule") { onPick(nil, nil) }
                    }
                } label: {
                    Text(rule?.rule.capitalized ?? "No rule")
                }
            }
        }
    }
}
