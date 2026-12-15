import SwiftUI

/// H1. Titles opened, newest first, grouped by day. Incognito records nothing.
struct HistoryScreen: View {
    var body: some View {
        TabStack(tab: .history) { HistoryRoot() }
    }
}

struct HistoryRoot: View {
    @Environment(AppModel.self) var app
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var entries: [HistoryEntry] = []
    @State var isLoaded = false
    @State var confirmsClear = false
    @State var errorMessage: String?

    var body: some View {
        Group {
            if isLoaded && entries.isEmpty {
                TabRootScroll(tab: .history) {
                    if app.preferences.incognito { IncognitoNote().padding(16) }
                    EmptyStateView(
                        systemImage: "clock",
                        title: "Nothing read yet",
                        message: "Titles you open show up here, newest first, so you can pick up where you left off."
                    )
                    .padding(.top, 40)
                }
            } else {
                ScrollViewReader { proxy in
                    List {
                        if app.preferences.incognito {
                            IncognitoNote().themedRow().id(ScrollTopAnchor.id)
                        }
                        ForEach(HistoryDay.group(entries)) { day in
                            Section(day.title) {
                                ForEach(day.entries) { entry in
                                    NavigationLink(value: AppRoute.title(entry.ref)) {
                                        HistoryRow(entry: entry)
                                    }
                                    .themedRow()
                                    .accessibilityIdentifier("history.entry")
                                    .id(entry.id == entries.first?.id && !app.preferences.incognito ? AnyHashable(ScrollTopAnchor.id) : AnyHashable(entry.id))
                                    .swipeActions {
                                        Button("Remove", role: .destructive) { Task { await remove(entry) } }
                                    }
                                    .contextMenu {
                                        Button("Remove from history", systemImage: "trash", role: .destructive) {
                                            Task { await remove(entry) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .themedList()
                    .onReselect(.history) { if !navigator.popToRoot(.history) { proxy.scrollToTop() } }
                }
            }
        }
        .navigationTitle("History")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !entries.isEmpty {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        confirmsClear = true
                    } label: {
                        Label("Clear history", systemImage: "trash")
                    }
                }
            }
        }
        .confirmationDialog("Clear all history?", isPresented: $confirmsClear, titleVisibility: .visible) {
            Button("Clear history", role: .destructive) { Task { await clear() } }
        } message: {
            Text("Your library and reading progress stay.")
        }
        .task(id: app.historyRevision) { await load() }
        .errorAlert($errorMessage)
    }

    func load() async {
        guard let client = app.client else { return }
        do {
            entries = try await client.history()
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoaded = true
    }

    func remove(_ entry: HistoryEntry) async {
        guard let client = app.client else { return }
        do { try await client.removeHistory(id: entry.id) } catch { errorMessage = error.localizedDescription }
        await load()
    }

    func clear() async {
        guard let client = app.client else { return }
        do { try await client.clearHistory() } catch { errorMessage = error.localizedDescription }
        await load()
    }
}

/// History entries of one calendar day.
struct HistoryDay: Identifiable {
    let day: Date
    let entries: [HistoryEntry]

    var id: Date { day }

    var title: String {
        let calendar = Calendar.current
        if calendar.isDateInToday(day) { return String(localized: "Today") }
        if calendar.isDateInYesterday(day) { return String(localized: "Yesterday") }
        return day.formatted(.dateTime.weekday(.wide).day().month(.wide))
    }

    /// Groups entries (already newest first) by the day they were read.
    static func group(_ entries: [HistoryEntry], calendar: Calendar = .current) -> [HistoryDay] {
        var days: [HistoryDay] = []
        for entry in entries {
            let day = calendar.startOfDay(for: Date(timeIntervalSince1970: TimeInterval(entry.lastReadAt)))
            if let last = days.last, last.day == day {
                days[days.count - 1] = HistoryDay(day: day, entries: last.entries + [entry])
            } else {
                days.append(HistoryDay(day: day, entries: [entry]))
            }
        }
        return days
    }
}

struct HistoryRow: View {
    let entry: HistoryEntry
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            CoverImage(sourceID: entry.sourceId, url: entry.coverUrl, cornerRadius: 6)
                .frame(width: 44)
            VStack(alignment: .leading, spacing: 3) {
                Text(entry.title)
                    .foregroundStyle(palette.label)
                    .lineLimit(2)
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(palette.secondaryLabel)
            }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }

    var subtitle: String {
        let time = Date(timeIntervalSince1970: TimeInterval(entry.lastReadAt)).formatted(date: .omitted, time: .shortened)
        if let chapter = entry.chapterLabel { return "\(chapter) · \(time)" }
        return time
    }
}

struct IncognitoNote: View {
    @Environment(\.palette) var palette

    var body: some View {
        Label("Incognito is on. Titles you open aren’t added to history.", systemImage: "eyeglasses")
            .font(.footnote)
            .foregroundStyle(palette.secondaryLabel)
    }
}
