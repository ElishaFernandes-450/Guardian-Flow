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
                Section { Text("Nothing logged for this day.").foregroundStyle(.secondary) }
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
