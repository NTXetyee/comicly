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
                        title: "No reading history",
                        message: "Chapters you read show up here by day, so you can pick up where you left off."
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
                            ListSection(verbatim: day.title) {
                                ForEach(day.entries) { entry in
                                    Button { open(entry) } label: { HistoryRow(entry: entry).contentShape(Rectangle()) }
                                    .buttonStyle(.plain)
                                    .themedRow()
                                    .accessibilityIdentifier("history.entry")
                                    .id(entry.id == entries.first?.id && !app.preferences.incognito ? AnyHashable(ScrollTopAnchor.id) : AnyHashable(entry.id))
                                    .swipeActions {
                                        Button("Remove", role: .destructive) { Task { await remove(entry) } }
                                    }
                                    .contextMenu {
                                        if entry.chapterKey != nil { Button("Go to title", systemImage: "info.circle") { navigator.push(.title(entry.ref)) } }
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
                    // On the button, which is where the question then points.
                    .confirmationDialog("Clear all history?", isPresented: $confirmsClear, titleVisibility: .visible) {
                        Button("Clear history", role: .destructive) { Task { await clear() } }
                    } message: {
                        Text("Titles stay in your library.")
                    }
                }
            }
        }
        .task(id: app.historyRevision) { await load() }
        .errorAlert($errorMessage)
    }

    /// Goes on reading where the title was left; one that was only opened shows its page.
    func open(_ entry: HistoryEntry) {
        if let chapter = entry.chapterKey { navigator.read(ReaderRequest(entry.ref, chapterKey: chapter)) } else { navigator.push(.title(entry.ref)) }
    }

    func load() async {
        guard let client = app.client else { return }
        do {
            entries = try await client.history(limit: 500)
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
                LanguageLine(sourceID: entry.sourceId, key: entry.key) {
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                }
            }
        }
        .padding(.vertical, 2)
        .accessibilityElement(children: .combine)
    }

    var subtitle: String {
        let time = Date(timeIntervalSince1970: TimeInterval(entry.lastReadAt)).formatted(date: .omitted, time: .shortened)
        if let chapter = entry.chapterLabel { return "\(CoreMessages.chapter(chapter)) · \(time)" }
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
