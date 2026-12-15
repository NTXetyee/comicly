import SwiftUI

/// L1 / L12. On iPhone the folder pill row sits under the title; on iPad (iOS 18+) folders are
/// sidebar destinations and each one shows this screen with `sidebarFolder` set.
struct LibraryScreen: View {
    /// Folder chosen in the iPad sidebar. nil = the Library destination itself (All).
    let sidebarFolder: Int64?
    /// The tab (or sidebar item) showing this screen, for re-tap handling.
    var tab: AppTab = .library

    @Environment(AppModel.self) var app
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: LibraryModel?
    @State var upcoming: Upcoming?
    /// Grid (L1) or list (L2), stored in the core.
    var layout: LibraryLayout { app.preferences.libraryListView ? .list : .grid }
    /// Most recently opened title, for the Resume button.
    @State var lastOpened: HistoryEntry?
    @State var editingFolders: LibraryEntry?
    @State var editingFolderIDs: [Int64] = []
    @State var removing: LibraryEntry?

    /// Folder pills show on the Library destination at every width (iPad opens with the sidebar
    /// collapsed into a tab bar), but not while the whole library is empty (owner decision #10).
    var showsFolderRow: Bool { sidebarFolder == nil && app.libraryCount > 0 }

    var body: some View {
        TabStack(tab: tab) {
            content
                .navigationTitle("Library")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        Menu {
                            Picker("Layout", selection: app.binding({ $0.libraryListView ? LibraryLayout.list : .grid }, { $0.libraryListView = $1 == .list })) {
                                Label("Grid", systemImage: "square.grid.2x2").tag(LibraryLayout.grid)
                                Label("List", systemImage: "list.bullet").tag(LibraryLayout.list)
                            }
                            Button("Display & filter", systemImage: "slider.horizontal.3") { upcoming = .display }
                        } label: {
                            Label("Display", systemImage: "slider.horizontal.3")
                        }
                    }
                }
                .overlay(alignment: .bottomTrailing) { resumeButton }
                .sheet(item: $upcoming) { ComingSoonSheet(upcoming: $0) }
                .sheet(item: $editingFolders) { entry in
                    FolderPickerSheet(mode: .edit, initial: editingFolderIDs) { ids in
                        Task {
                            guard let client = app.client else { return }
                            try? await client.setTitleFolders(titleID: entry.id, folderIDs: ids)
                        }
                    }
                }
                .confirmationDialog(
                    removing.map { String(localized: "Remove “\($0.name)” from your library?") } ?? "",
                    isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
                    titleVisibility: .visible
                ) {
                    Button("Remove", role: .destructive) {
                        if let entry = removing {
                            Task { try? await app.client?.removeFromLibrary(titleID: entry.id) }
                        }
                    }
                }
        }
        .task(id: app.libraryRevision) {
            if model == nil { model = LibraryModel(client: app.client, folderID: sidebarFolder) }
            await model?.load()
        }
        .task(id: app.historyRevision) {
            lastOpened = try? await app.client?.history(limit: 1).first
        }
        .onChange(of: app.folders) { _, folders in
            Task { await model?.validateSelection(against: folders) }
        }
        .onChange(of: app.preferences.showAllFolder, initial: true) { _, showsAll in
            // Without an "All" pill the row starts on the first folder.
            guard showsFolderRow, !showsAll, model?.selectedFolderID == nil, let first = app.folders.first else { return }
            Task { await model?.select(folderID: first.id) }
        }
    }

    @ViewBuilder
    var content: some View {
        ScrollViewReader { proxy in
            ScrollView {
                ScrollTopAnchor()
                VStack(alignment: .leading, spacing: 12) {
                    if let model, app.libraryCount > 0 || sidebarFolder != nil {
                        Text(LibraryModel.statusLine(folder: model.selectedFolderID.flatMap(app.folder(id:)), count: model.titleCount))
                            .font(.footnote)
                            .foregroundStyle(palette.secondaryLabel)
                            .padding(.horizontal, 16)
                        if showsFolderRow {
                            FolderPillRow(
                                folders: app.folders,
                                showsAll: app.preferences.showAllFolder,
                                allCount: app.libraryCount,
                                selection: model.selectedFolderID
                            ) { id in
                                Task { await model.select(folderID: id) }
                            }
                        }
                    }
                    if let model {
                        switch model.state {
                        case .loading:
                            ProgressView().frame(maxWidth: .infinity).padding(.top, 80)
                        case .empty:
                            emptyLibrary
                        case .titles(let items):
                            LibraryTitles(items: items, preferences: app.preferences, layout: layout) { entry in
                                Button("Edit folders", systemImage: "folder") { editFolders(entry) }
                                Button("Remove from library", systemImage: "trash", role: .destructive) { removing = entry }
                            }
                        case .failed(let message):
                            EmptyStateView(systemImage: "exclamationmark.triangle", title: "Couldn’t load your library", message: LocalizedStringKey(message))
                        }
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, 24)
            }
            .themedBackground()
            .onReselect(tab) { if !navigator.popToRoot(tab) { proxy.scrollToTop() } }
        }
    }

    /// Floating Resume button: reopens the most recently opened title.
    @ViewBuilder
    var resumeButton: some View {
        if app.preferences.resumeButton, app.libraryCount > 0, let entry = lastOpened {
            Button {
                navigator.push(.title(entry.ref))
            } label: {
                Label("Resume", systemImage: "play.fill")
                    .font(.headline)
                    .foregroundStyle(palette.onAccent)
                    .padding(.horizontal, 20)
                    .frame(minHeight: 50)
                    .background(palette.accent, in: Capsule())
                    .shadow(color: .black.opacity(0.25), radius: 8, y: 4)
            }
            .buttonStyle(.plain)
            .padding(16)
            .accessibilityHint(Text("Opens \(entry.title)"))
        }
    }

    func editFolders(_ entry: LibraryEntry) {
        Task {
            editingFolderIDs = (try? await app.client?.titleFolders(titleID: entry.id)) ?? []
            editingFolders = entry
        }
    }

    var emptyLibrary: some View {
        EmptyStateView(
            systemImage: "books.vertical",
            title: "Your library is empty",
            message: "Connect a tracker to bring your lists over, or browse sources and add titles yourself."
        ) {
            Button("Connect a tracker") { upcoming = .tracker }
                .buttonStyle(PrimaryButtonStyle())
            SecondaryButton("Browse sources") { navigator.tab = .browse }
            TextLinkButton("Import a backup") { upcoming = .backups }
        }
        .padding(.top, 40)
    }
}

extension LibraryModel {
    var titleCount: Int {
        if case .titles(let items) = state { return items.count }
        return 0
    }
}

/// Horizontally scrolling folder pills: All, then tracker folders, then custom folders.
struct FolderPillRow: View {
    let folders: [FolderItem]
    var showsAll = true
    var allCount = 0
    let selection: Int64?
    let onSelect: (Int64?) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                if showsAll {
                    FolderPill(title: String(localized: "All"), count: allCount, isSelected: selection == nil) { onSelect(nil) }
                }
                ForEach(folders) { folder in
                    FolderPill(title: folder.name, count: folder.titleCount, isSelected: selection == folder.id) {
                        onSelect(folder.id)
                    }
                }
            }
            .padding(.horizontal, 16)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Folders")
    }
}

struct FolderPill: View {
    let title: String
    let count: Int?
    let isSelected: Bool
    let action: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Text(title).font(.subheadline.weight(.semibold))
                if let count, count > 0 {
                    CountBadge(count: count, selected: isSelected)
                }
            }
            .foregroundStyle(isSelected ? palette.onAccent : palette.label)
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .frame(minHeight: 40)
            .background(isSelected ? palette.accent : palette.fill, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(count.map { "\(title), \($0) titles" } ?? title)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

enum LibraryLayout: String, Sendable {
    case grid, list
}

/// Library titles as a cover grid (L1) or a list (L2). Honours cover title, columns and badges;
/// tapping opens the title page (resume reading arrives with the reader in M2).
struct LibraryTitles<Actions: View>: View {
    let items: [LibraryEntry]
    let preferences: Preferences
    let layout: LibraryLayout
    @ViewBuilder var actions: (LibraryEntry) -> Actions
    @Environment(\.horizontalSizeClass) var sizeClass
    @Environment(\.verticalSizeClass) var verticalSizeClass
    @Environment(\.palette) var palette

    var body: some View {
        switch layout {
        case .grid: grid
        case .list: list
        }
    }

    var grid: some View {
        // Portrait phones use the portrait count; landscape and iPad use the landscape count.
        let count = sizeClass == .compact && verticalSizeClass == .regular
            ? preferences.gridColumnsPortrait
            : preferences.gridColumnsLandscape
        let columns = Array(repeating: GridItem(.flexible(), spacing: 10), count: max(count, 1))
        return LazyVGrid(columns: columns, spacing: 14) {
            ForEach(items) { item in
                NavigationLink(value: AppRoute.title(item.ref)) {
                    CoverTile(sourceID: item.sourceID, coverURL: item.coverURL, title: item.name, titleMode: preferences.coverTitle) {
                        badges(for: item)
                    }
                }
                .buttonStyle(.plain)
                .contextMenu { actions(item) }
                .accessibilityLabel(accessibilityLabel(item))
                .accessibilityIdentifier("library.tile")
            }
        }
        .padding(.horizontal, 16)
    }

    var list: some View {
        LazyVStack(spacing: 0) {
            ForEach(items) { item in
                NavigationLink(value: AppRoute.title(item.ref)) {
                    HStack(spacing: 12) {
                        CoverImage(sourceID: item.sourceID, url: item.coverURL, cornerRadius: 6)
                            .frame(width: 48)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(item.name).foregroundStyle(palette.label).lineLimit(2)
                            Text(item.sourceID).font(.footnote).foregroundStyle(palette.secondaryLabel)
                        }
                        Spacer()
                        badges(for: item)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .contextMenu { actions(item) }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(accessibilityLabel(item))
                .accessibilityAddTraits(.isButton)
                Divider().overlay(palette.separator).padding(.leading, 76)
            }
        }
    }

    @ViewBuilder
    func badges(for item: LibraryEntry) -> some View {
        HStack(spacing: 4) {
            if preferences.badgeUnread, item.unreadCount > 0 {
                badge(item.unreadCount, fill: palette.accent, text: palette.onAccent)
            }
            if preferences.badgeDownloaded, item.downloadedCount > 0 {
                badge(item.downloadedCount, fill: palette.surface, text: palette.label)
            }
        }
    }

    func badge(_ value: Int, fill: Color, text: Color) -> some View {
        Text(value, format: .number)
            .font(.caption2.weight(.bold))
            .foregroundStyle(text)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(fill, in: Capsule())
    }

    func accessibilityLabel(_ item: LibraryEntry) -> String {
        item.unreadCount > 0 ? String(localized: "\(item.name), \(item.unreadCount) unread") : item.name
    }
}
