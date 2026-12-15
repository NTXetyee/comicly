import SwiftUI

enum SettingsPage: String, Hashable, CaseIterable, Identifiable {
    case tracking, incognito
    case appearance, library, reader, upscaling, downloads
    case sourceLists, backups
    case advanced, about, donate

    var id: String { rawValue }

    var title: String {
        switch self {
        case .tracking: String(localized: "Tracking")
        case .incognito: String(localized: "Incognito mode")
        case .appearance: String(localized: "Appearance")
        case .library: String(localized: "Library")
        case .reader: String(localized: "Reader")
        case .upscaling: String(localized: "Upscaling")
        case .downloads: String(localized: "Downloads")
        case .sourceLists: String(localized: "Source Lists")
        case .backups: String(localized: "Backups & Import")
        case .advanced: String(localized: "Advanced")
        case .about: String(localized: "About")
        case .donate: String(localized: "Donate")
        }
    }

    var systemImage: String {
        switch self {
        case .tracking: "dot.radiowaves.left.and.right"
        case .incognito: "eyeglasses"
        case .appearance: "paintpalette.fill"
        case .library: "books.vertical.fill"
        case .reader: "book.fill"
        case .upscaling: "sparkles"
        case .downloads: "arrow.down"
        case .sourceLists: "list.bullet.rectangle.fill"
        case .backups: "archivebox.fill"
        case .advanced: "wrench.and.screwdriver.fill"
        case .about: "info"
        case .donate: "heart.fill"
        }
    }

    var tint: Color {
        switch self {
        case .tracking: SettingsTint.tracking
        case .incognito: SettingsTint.incognito
        case .appearance: SettingsTint.appearance
        case .library: SettingsTint.library
        case .reader: SettingsTint.reader
        case .upscaling: SettingsTint.upscale
        case .downloads: SettingsTint.downloads
        case .sourceLists: SettingsTint.lists
        case .backups: SettingsTint.backups
        case .advanced: SettingsTint.advanced
        case .about: SettingsTint.about
        case .donate: SettingsTint.donate
        }
    }

    var subtitle: String? {
        switch self {
        case .donate: String(localized: "Comicly is free and open source")
        default: nil
        }
    }

    /// Pages not built yet open a "Coming in M<n>" page.
    var upcoming: Upcoming? {
        switch self {
        case .appearance, .library, .about, .incognito, .sourceLists, .advanced: nil
        case .tracking: .tracker
        case .reader: .reader
        case .upscaling: .upscaling
        case .downloads: .downloads
        case .backups: .backups
        case .donate: .donate
        }
    }

    struct RowGroup: Identifiable {
        let header: String
        let pages: [SettingsPage]
        var id: String { header }
    }

    static let groups: [RowGroup] = [
        RowGroup(header: String(localized: "General"), pages: [.appearance, .library, .reader, .upscaling, .downloads]),
        RowGroup(header: String(localized: "Sync & data"), pages: [.tracking, .sourceLists, .backups]),
        // Donate stays hidden until a payment platform is chosen (owner decision #2).
        RowGroup(header: String(localized: "Other"), pages: [.advanced, .about]),
    ]

    /// Settings search: pages whose title matches the query, in display order.
    static func matching(_ query: String) -> [SettingsPage] {
        let q = query.trimmingCharacters(in: .whitespaces)
        let all = groups.flatMap(\.pages)
        guard !q.isEmpty else { return all }
        return all.filter { $0.title.localizedStandardContains(q) }
    }
}

/// Pages pushed below a settings page (value-based so a tab re-tap can pop them).
enum SettingsRoute: Hashable {
    case folders
    case licenses
}

/// T1. Stack on iPhone, list + detail on iPad. Both stacks are path-bound so re-tapping the
/// Settings tab pops back to the root (F1).
struct SettingsScreen: View {
    @Environment(\.horizontalSizeClass) var sizeClass
    @Environment(Navigator.self) var navigator
    @State var selection: SettingsPage? = .appearance

    var body: some View {
        @Bindable var navigator = navigator
        if sizeClass == .regular {
            NavigationSplitView {
                SettingsRootList(selection: $selection)
            } detail: {
                NavigationStack(path: $navigator.settingsDetailPath) {
                    SettingsDestination(page: selection ?? .appearance)
                        .settingsDestinations()
                }
                .id(selection)
            }
            .navigationSplitViewStyle(.balanced)
            .onChange(of: selection) { navigator.settingsDetailPath = NavigationPath() }
        } else {
            NavigationStack(path: $navigator.settingsPath) {
                SettingsRootList(selection: nil)
                    .navigationDestination(for: SettingsPage.self) { SettingsDestination(page: $0) }
                    .settingsDestinations()
            }
        }
    }
}

extension View {
    /// Registers the pages that settings pages push.
    func settingsDestinations() -> some View {
        navigationDestination(for: SettingsRoute.self) { route in
            switch route {
            case .folders: FoldersEditor()
            case .licenses: LicensesView()
            }
        }
    }
}

struct SettingsDestination: View {
    let page: SettingsPage

    var body: some View {
        switch page {
        case .appearance: AppearanceSettingsView()
        case .library: LibrarySettingsView()
        case .about: AboutView()
        case .sourceLists: SourceListsView()
        case .advanced: AdvancedSettingsView()
        default:
            if let upcoming = page.upcoming { ComingSoonView(upcoming: upcoming) }
        }
    }
}

struct SettingsRootList: View {
    let selection: Binding<SettingsPage?>?
    @State var query = ""
    @Environment(\.palette) var palette
    @Environment(Navigator.self) var navigator

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if let selection {
                    List(selection: selection) { rows }
                } else {
                    List { rows }
                }
            }
            .themedList()
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search settings")
            .onReselect(.settings) {
                // Pop the pushed pages first; at the root, scroll to the top.
                if selection != nil, !navigator.settingsDetailPath.isEmpty {
                    navigator.settingsDetailPath = NavigationPath()
                } else if selection == nil, !navigator.settingsPath.isEmpty {
                    navigator.settingsPath = NavigationPath()
                } else {
                    proxy.scrollToTop()
                }
            }
        }
    }

    @ViewBuilder
    var rows: some View {
        if query.isEmpty {
            Section {
                NavigationLink(value: SettingsPage.tracking) {
                    TrackerCard()
                }
                .themedRow()
                .id(ScrollTopAnchor.id)
            }
            Section {
                IncognitoRow()
                    .themedRow()
            }
            ForEach(SettingsPage.groups) { group in
                Section(group.header) {
                    ForEach(group.pages) { page in
                        NavigationLink(value: page) { SettingsRowLabel(page: page) }
                            .themedRow()
                    }
                }
            }
        } else {
            let results = SettingsPage.matching(query)
            if results.isEmpty {
                Text("No settings match “\(query)”")
                    .foregroundStyle(palette.secondaryLabel)
                    .themedRow()
            } else {
                Section {
                    ForEach(results) { page in
                        NavigationLink(value: page) { SettingsRowLabel(page: page) }
                            .themedRow()
                            .id(page == results.first ? ScrollTopAnchor.id : page.id)
                    }
                }
            }
        }
    }
}

struct SettingsRowLabel: View {
    let page: SettingsPage
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            IconTile(systemImage: page.systemImage, color: page.tint)
            VStack(alignment: .leading, spacing: 2) {
                Text(page.title).foregroundStyle(palette.label)
                if let subtitle = page.subtitle {
                    Text(subtitle).font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
            }
        }
        .padding(.vertical, 2)
    }
}

/// Preferred tracker card. No tracker until M3, so it invites the user to connect one.
struct TrackerCard: View {
    @Environment(\.palette) var palette
    @ScaledMetric(relativeTo: .body) var size: CGFloat = 44

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "person.crop.circle.badge.plus")
                .font(.system(size: size * 0.5, weight: .semibold))
                .foregroundStyle(palette.onAccent)
                .frame(width: size, height: size)
                .background(palette.accent, in: RoundedRectangle(cornerRadius: size * 0.24, style: .continuous))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text("No preferred tracker").font(.headline).foregroundStyle(palette.label)
                }
                Text("Connect AniList, MyAnimeList or another tracker")
                    .font(.footnote)
                    .foregroundStyle(palette.secondaryLabel)
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
        .accessibilityHint("Opens tracking settings")
    }
}

struct IncognitoRow: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        Toggle(isOn: app.binding({ $0.incognito }, { $0.incognito = $1 })) {
            HStack(spacing: 12) {
                IconTile(systemImage: SettingsPage.incognito.systemImage, color: SettingsPage.incognito.tint)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Incognito mode").foregroundStyle(palette.label)
                    Text("Pauses history and tracker sync")
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                }
            }
        }
        .accentToggle()
    }
}
