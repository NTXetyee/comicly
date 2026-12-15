import SwiftUI

/// L1 / L12. On iPhone the folder pill row sits under the title; on iPad (iOS 18+) folders are
/// sidebar destinations and each one shows this screen with `sidebarFolder` set.
struct LibraryScreen: View {
    /// Folder chosen in the iPad sidebar. nil = the Library destination itself (All).
    let sidebarFolder: Int64?

    @Environment(AppModel.self) var app
    @Environment(Navigator.self) var navigator
    @Environment(\.horizontalSizeClass) var sizeClass
    @Environment(\.palette) var palette
    @State var model: LibraryModel?
    @State var upcoming: Upcoming?

    /// Folder pills show on compact widths, and on iOS 17 where there's no sidebar.
    var showsFolderRow: Bool {
        guard sidebarFolder == nil else { return false }
        if #available(iOS 18, *) { return sizeClass != .regular }
        return true
    }

    var body: some View {
        NavigationStack {
            content
                .navigationTitle("Library")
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
    }

    @ViewBuilder
    var content: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if let model {
                    Text(LibraryModel.statusLine(folder: model.selectedFolderID.flatMap(app.folder(id:)), count: model.titleCount))
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                        .padding(.horizontal, 16)
                    if showsFolderRow {
                        FolderPillRow(
                            folders: app.folders,
                            selection: model.selectedFolderID
                        ) { id in
                            Task { await model.select(folderID: id) }
                        }
                    }
                    switch model.state {
                    case .loading:
                        ProgressView().frame(maxWidth: .infinity).padding(.top, 80)
                    case .empty:
                        emptyLibrary
                    case .titles(let items):
                        LibraryGrid(items: items, portraitColumns: app.appearance.gridColumnsPortrait)
                    case .failed(let message):
                        EmptyStateView(systemImage: "exclamationmark.triangle", title: "Couldn’t load your library", message: LocalizedStringKey(message))
                    }
                }
            }
            .padding(.bottom, 24)
        }
        .themedBackground()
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
    let selection: Int64?
    let onSelect: (Int64?) -> Void

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 8) {
                FolderPill(title: String(localized: "All"), count: nil, isSelected: selection == nil) { onSelect(nil) }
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
    let portraitColumns: Int
    @Environment(\.horizontalSizeClass) var sizeClass
    @Environment(\.palette) var palette

    var body: some View {
        let columns = sizeClass == .regular
            ? [GridItem(.adaptive(minimum: 130), spacing: 12)]
            : Array(repeating: GridItem(.flexible(), spacing: 10), count: portraitColumns)
        LazyVGrid(columns: columns, spacing: 12) {
            ForEach(items) { item in
                ZStack(alignment: .bottomLeading) {
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(palette.surfaceRaised)
                        .aspectRatio(2 / 3, contentMode: .fit)
                    Text(item.name)
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(palette.label)
                        .lineLimit(2)
                        .padding(8)
                }
                .overlay(alignment: .topTrailing) {
                    if item.unreadCount > 0 {
                        Text(item.unreadCount, format: .number)
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(palette.onAccent)
                            .padding(.horizontal, 6).padding(.vertical, 2)
                            .background(palette.accent, in: Capsule())
                            .padding(6)
                    }
                }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(item.unreadCount > 0 ? "\(item.name), \(item.unreadCount) unread" : item.name)
            }
        }
        .padding(.horizontal, 16)
    }
}
