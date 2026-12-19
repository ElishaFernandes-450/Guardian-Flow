import SwiftUI
import GFCore

/// The weekly daily-limit schedule, downtime hours, school hours, web filter and emergency
/// contacts for one child. Mirrors Android's weekly-schedule / downtime / school-hours / web
/// filter / emergency-contacts screens, combined into one place for now.
struct ScheduleScreen: View {
    let client: SupabaseClient
    let child: ChildRow
    private var family: ParentFamily { ParentFamily(client: client) }

    private static let dayLabels = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"]

    @State private var controls: ChildControls?
    @State private var dailyEnabled = false
    @State private var weeklyText: [String] = Array(repeating: "120", count: 7)
    @State private var downtimeEnabled = false
    @State private var downtimeStart = "21:00"
    @State private var downtimeEnd = "07:00"
    @State private var schoolEnabled = false
    @State private var schoolStart = "08:00"
    @State private var schoolEnd = "15:00"
    @State private var webFilter = "explicit"
    @State private var safesearch = "filter"
    @State private var contacts: [EmergencyContact] = []
    @State private var newContactName = ""
    @State private var newContactNumber = ""
    @State private var error: String?
    @State private var busy = false
    @State private var loading = false

    var body: some View {
        List {
            if loading {
                Section { ProgressView() }
            } else {
                Section("Daily time limit by day") {
                    Toggle("Use a daily limit", isOn: $dailyEnabled)
                    if dailyEnabled {
                        ForEach(0..<7, id: \.self) { index in
                            HStack {
                                Text(Self.dayLabels[index]).frame(width: 44, alignment: .leading)
                                TextField("Minutes", text: $weeklyText[index])
                                    .keyboardType(.numberPad)
                            }
                        }
                    }
                }

                Section("Downtime") {
                    Toggle("Turn on downtime", isOn: $downtimeEnabled)
                    if downtimeEnabled {
                        HStack { Text("Starts"); Spacer(); TextField("HH:mm", text: $downtimeStart).multilineTextAlignment(.trailing) }
                        HStack { Text("Ends"); Spacer(); TextField("HH:mm", text: $downtimeEnd).multilineTextAlignment(.trailing) }
                    }
                }

                Section("School hours") {
                    Toggle("Turn on school hours", isOn: $schoolEnabled)
                    if schoolEnabled {
                        HStack { Text("Starts"); Spacer(); TextField("HH:mm", text: $schoolStart).multilineTextAlignment(.trailing) }
                        HStack { Text("Ends"); Spacer(); TextField("HH:mm", text: $schoolEnd).multilineTextAlignment(.trailing) }
                    }
                }

                Section("Web filter") {
                    Picker("Filter level", selection: $webFilter) {
                        Text("Explicit sites only").tag("explicit")
                        Text("Moderate").tag("moderate")
                        Text("Strict").tag("strict")
                    }
                    Picker("Safe search", selection: $safesearch) {
                        Text("Filter").tag("filter")
                        Text("Off").tag("off")
                    }
                }

                Section("Emergency contacts") {
                    ForEach(contacts, id: \.number) { contact in
                        VStack(alignment: .leading) {
                            Text(contact.name.isEmpty ? contact.number : contact.name)
                            if !contact.name.isEmpty { Text(contact.number).font(.footnote).foregroundStyle(.secondary) }
                        }
                    }
                    .onDelete { offsets in contacts.remove(atOffsets: offsets) }
                    HStack {
                        TextField("Name", text: $newContactName)
                        TextField("Phone number", text: $newContactNumber).keyboardType(.phonePad)
                        Button("Add") {
                            let number = newContactNumber.trimmingCharacters(in: .whitespaces)
                            guard !number.isEmpty else { return }
                            contacts.append(EmergencyContact(name: newContactName.trimmingCharacters(in: .whitespaces), number: number))
                            newContactName = ""; newContactNumber = ""
                        }
                        .disabled(newContactNumber.trimmingCharacters(in: .whitespaces).isEmpty)
                    }
                }

                Section {
                    Button(busy ? "Saving…" : "Save all") { save() }
                        .disabled(busy)
                }
            }

            if let error {
                Section { Text(error).foregroundStyle(.red) }
            }
        }
        .navigationTitle("\(child.name)'s schedule")
        .task { await load() }
    }

    private func load() async {
        loading = true
        let result = await family.controls(childId: child.id)
        switch result {
        case .ok(let value):
            controls = value
            if let value {
                dailyEnabled = value.dailyEnabled
                weeklyText = value.weekly.map(String.init)
                downtimeEnabled = value.downtimeEnabled
                downtimeStart = value.downtimeStart
                downtimeEnd = value.downtimeEnd
                schoolEnabled = value.schoolEnabled
                schoolStart = value.schoolStart
                schoolEnd = value.schoolEnd
                webFilter = value.webFilter
                safesearch = value.safesearch
                contacts = value.emergency
            }
        case .err(_, let message, _): error = message
        }
        loading = false
    }

    private func save() {
        let weekly = weeklyText.map { Int($0.trimmingCharacters(in: .whitespaces)) ?? 120 }
        busy = true
        Task {
            async let weeklyResult = family.setWeeklyLimits(childId: child.id, weekly: weekly, enabled: dailyEnabled)
            async let downtimeResult = family.setDowntime(childId: child.id, enabled: downtimeEnabled, start: downtimeStart, end: downtimeEnd)
            async let schoolResult = family.setSchoolHours(childId: child.id, enabled: schoolEnabled, start: schoolStart, end: schoolEnd)
            async let filterResult = family.setWebFilter(childId: child.id, filter: webFilter, safesearch: safesearch)
            async let contactsResult = family.setEmergencyContacts(childId: child.id, contacts: contacts)

            let results = await [weeklyResult, downtimeResult, schoolResult, filterResult, contactsResult]
            busy = false
            for result in results {
                if case .err(_, let message, _) = result { error = message; return }
            }
            await load()
        }
    }
}
