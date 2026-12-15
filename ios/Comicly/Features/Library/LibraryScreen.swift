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

    /// Folder pills show on the Library destination at every width (iPad opens with the sidebar
    /// collapsed into a tab bar), but not while the whole library is empty (owner decision #10).
    var showsFolderRow: Bool { sidebarFolder == nil && app.libraryCount > 0 }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Library")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .primaryAction) {
                        Button {
                            upcoming = .display
                        } label: {
                            Label("Display", systemImage: "slider.horizontal.3")
                        }
                    }
                }
                .sheet(item: $upcoming) { ComingSoonSheet(upcoming: $0) }
        }
        .task(id: app.libraryRevision) {
            if model == nil { model = LibraryModel(client: app.client, folderID: sidebarFolder) }
            await model?.load()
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
                            LibraryGrid(items: items, preferences: app.preferences)
                        case .failed(let message):
                            EmptyStateView(systemImage: "exclamationmark.triangle", title: "Couldn’t load your library", message: LocalizedStringKey(message))
                        }
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, 24)
            }
            .themedBackground()
            .onReselect(tab) { proxy.scrollToTop() }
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

/// Cover grid. Titles only arrive with sources in M1; covers are placeholders until then.
struct LibraryGrid: View {
    let items: [LibraryEntry]
    let preferences: Preferences
    @Environment(\.horizontalSizeClass) var sizeClass
    @Environment(\.verticalSizeClass) var verticalSizeClass
    @Environment(\.palette) var palette

    var body: some View {
        // Portrait phones use the portrait count; landscape and iPad use the landscape count.
        let count = sizeClass == .compact && verticalSizeClass == .regular
            ? preferences.gridColumnsPortrait
            : preferences.gridColumnsLandscape
        let columns = Array(repeating: GridItem(.flexible(), spacing: 10), count: max(count, 1))
        LazyVGrid(columns: columns, spacing: 12) {
            ForEach(items) { item in
                VStack(alignment: .leading, spacing: 4) {
                    ZStack(alignment: .bottomLeading) {
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(palette.surfaceRaised)
                            .aspectRatio(2 / 3, contentMode: .fit)
                        if preferences.coverTitle == .onCover {
                            Text(item.name)
                                .font(.footnote.weight(.semibold))
                                .foregroundStyle(palette.label)
                                .lineLimit(2)
                                .padding(8)
                        }
                    }
                    .overlay(alignment: .topTrailing) { badges(for: item) }
                    if preferences.coverTitle == .below {
                        Text(item.name)
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(palette.label)
                            .lineLimit(2)
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(item.unreadCount > 0 ? "\(item.name), \(item.unreadCount) unread" : item.name)
            }
        }
        .padding(.horizontal, 16)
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
        .padding(6)
    }

    func badge(_ value: Int, fill: Color, text: Color) -> some View {
        Text(value, format: .number)
            .font(.caption2.weight(.bold))
            .foregroundStyle(text)
            .padding(.horizontal, 6).padding(.vertical, 2)
            .background(fill, in: Capsule())
    }
}
