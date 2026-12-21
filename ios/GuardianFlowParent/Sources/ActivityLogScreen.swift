import SwiftUI
import GFCore

/// The silent text log for one child, one day at a time: which app was open and what its
/// on-screen title said. No picture is ever part of this — mirrors Android's activity log screen.
struct ActivityLogScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var day = Date()
    @State private var rows: [ActivityRow] = []
    @State private var error: String?
    @State private var loading = false

    private static let dayFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateStyle = .medium
        return f
    }()

    private static let timeFormatter: DateFormatter = {
        let f = DateFormatter()
        f.timeStyle = .short
        return f
    }()

    var body: some View {
        List {
            Section {
                Text("What \(child.name) had open").font(.headline)
                Text("Text only — the app name and the screen's title, sent quietly about every 2 minutes. No picture. Fills in only once Activity log is turned on in \(child.name)'s phone settings.")
                    .font(.footnote).foregroundStyle(.secondary)
            }
            Section {
                HStack {
                    Button {
                        day = Calendar.current.date(byAdding: .day, value: -1, to: day) ?? day
                    } label: {
                        Image(systemName: "chevron.left")
                    }
                    Spacer()
                    Text(Self.dayFormatter.string(from: day))
                    Spacer()
                    Button {
                        day = Calendar.current.date(byAdding: .day, value: 1, to: day) ?? day
                    } label: {
                        Image(systemName: "chevron.right")
                    }
                    .disabled(Calendar.current.isDateInToday(day))
                }
            }

            if loading {
                Section { ProgressView() }
            } else if rows.isEmpty {
                Section { Text("Nothing yet for this day. It only fills in once Activity log is turned on in \(child.name)'s settings.").foregroundStyle(.secondary) }
            } else {
                Section {
                    ForEach(rows) { row in
                        VStack(alignment: .leading, spacing: 2) {
                            Text(row.appName).font(.body)
                            if !row.title.isEmpty {
                                Text(row.title).font(.footnote).foregroundStyle(.secondary).lineLimit(2)
                            }
                            Text("\(Self.timeFormatter.string(from: row.startedAt)) – \(Self.timeFormatter.string(from: row.endedAt))")
                                .font(.caption2).foregroundStyle(.secondary)
                        }
                    }
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("\(child.name)'s activity")
        .onChange(of: day) { _ in Task { await load() } }
        .task { await load() }
    }

    private func load() async {
        loading = true
        let result = await family.activityLog(childId: child.id, day: day)
        loading = false
        switch result {
        case .ok(let value): rows = value
        case .err(_, let message, _): error = message
        }
    }
}
