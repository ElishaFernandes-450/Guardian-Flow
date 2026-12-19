import SwiftUI
import Charts
import GFCore

/// Screen time for one child: a week-at-a-glance bar chart plus today's per-app breakdown.
/// Mirrors Android's usage/usageWeek screens.
struct UsageScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    @State private var week: [DayTotal] = []
    @State private var todayApps: [UsageApp] = []
    @State private var error: String?
    @State private var loading = false

    private static let dayLabel: DateFormatter = {
        let f = DateFormatter()
        f.dateFormat = "EEE"
        return f
    }()

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else {
                Section("Last 7 days") {
                    Chart(week) { day in
                        BarMark(
                            x: .value("Day", Self.dayLabel.string(from: day.date)),
                            y: .value("Minutes", day.seconds / 60)
                        )
                    }
                    .frame(height: 180)
                }

                Section("Today, by app") {
                    if todayApps.isEmpty {
                        Text("No usage recorded today yet.").foregroundStyle(.secondary)
                    }
                    ForEach(todayApps) { app in
                        HStack {
                            Text(app.name)
                            Spacer()
                            Text(formatted(seconds: app.seconds)).foregroundStyle(.secondary)
                        }
                    }
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("\(child.name)'s screen time")
        .task { await load() }
    }

    private func formatted(seconds: Int) -> String {
        let minutes = seconds / 60
        if minutes < 60 { return "\(minutes)m" }
        return "\(minutes / 60)h \(minutes % 60)m"
    }

    private func load() async {
        loading = true
        async let weekResult = family.usageWeek(childId: child.id, today: Date())
        async let todayResult = family.usageForDay(childId: child.id, day: Date())
        switch await weekResult {
        case .ok(let value): week = value
        case .err(_, let message, _): error = message
        }
        switch await todayResult {
        case .ok(let value): todayApps = value
        case .err(_, let message, _): error = message
        }
        loading = false
    }
}
