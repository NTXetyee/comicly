import SwiftUI

extension SettingsPage {
    var tint: Color {
        switch self {
        case .appearance: SettingsTint.appearance
        case .library: SettingsTint.library
        case .reader: SettingsTint.reader
        case .upscaling: SettingsTint.upscale
        case .downloads: SettingsTint.downloads
        case .tracking: SettingsTint.tracking
        case .deviceSync: SettingsTint.deviceSync
        case .sourceLists: SettingsTint.lists
        case .backups: SettingsTint.backups
        case .advanced: SettingsTint.advanced
        case .about: SettingsTint.about
        }
    }
}

/// T1. One stack on iPhone and an upright iPad mini; list and page side by side where there is room for both. Both follow
/// `Navigator`, so re-tapping the Settings tab goes back (F1).
struct SettingsScreen: View {
    @Environment(Navigator.self) var navigator

    var body: some View {
        @Bindable var navigator = navigator
        GeometryReader { space in
            if space.size.width >= 900 {
                HStack(spacing: 0) {
                    NavigationStack { SettingsRootList(isBeside: true) }
                        .frame(width: 340)
                    Divider().ignoresSafeArea()
                    NavigationStack(path: navigator.path(for: .settings)) {
                        SettingsDestination(page: navigator.settingsPage ?? .appearance).appDestinations()
                    }
                    .id(navigator.settingsPage)
                }
            } else {
                NavigationStack(path: $navigator.settingsStack) {
                    SettingsRootList(isBeside: false).appDestinations()
                }
            }
        }
        .themedBackground()
    }
}

struct SettingsDestination: View {
    let page: SettingsPage

    var body: some View {
        switch page {
        case .appearance: AppearanceSettingsView()
        case .library: LibrarySettingsView()
        case .reader: ReaderSettingsView()
        case .upscaling: UpscalingSettingsView()
        case .downloads: DownloadSettingsView()
        case .tracking: TrackingSettingsView()
        case .deviceSync: DeviceSyncView()
        case .sourceLists: SourceListsView()
        case .backups: BackupsView()
        case .advanced: AdvancedSettingsView()
        case .about: AboutView()
        }
    }
}

struct SettingsRootList: View {
    /// The page shows beside this list instead of over it.
    let isBeside: Bool
    /// Opened over another tab's page: what it leads to goes on that tab's stack.
    var isPushed = false
    @State var query = ""
    @Environment(\.palette) var palette
    @Environment(Navigator.self) var navigator

    var body: some View {
        ScrollViewReader { proxy in
            List { rows }
                .themedList()
                .navigationTitle("Settings")
                .navigationBarTitleDisplayMode(.inline)
                .searchable(text: $query, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search settings")
                .onReselect(.settings) {
                    if isPushed { return }
                    // Pop the pushed pages first; at the root, scroll to the top.
                    if navigator.popToRoot(.settings) { return }
                    if !isBeside, navigator.settingsPage != nil { navigator.choose(settings: nil) } else { proxy.scrollToTop() }
                }
        }
    }

    @ViewBuilder
    var rows: some View {
        if query.isEmpty {
            Section { row(.tracking) { TrackerCard() }.id(ScrollTopAnchor.id) }
            Section { IncognitoRow().themedRow() }
            ForEach(SettingsPage.groups) { group in
                ListSection(verbatim: group.header) { ForEach(group.pages) { page in row(page) { SettingsRowLabel(page: page) } } }
            }
        } else {
            let results = SettingsPage.matching(query)
            if results.isEmpty {
                Text("No settings match “\(query)”").foregroundStyle(palette.secondaryLabel).themedRow()
            } else {
                Section { ForEach(results) { page in row(page) { SettingsRowLabel(page: page) } } }
            }
        }
    }

    func row(_ page: SettingsPage, @ViewBuilder _ label: () -> some View) -> some View {
        let isOpen = isBeside && (navigator.settingsPage ?? .appearance) == page
        return Button { if isPushed { navigator.push(.settings(page)) } else { navigator.choose(settings: page) } } label: {
            HStack {
                label()
                Spacer(minLength: 8)
                if !isBeside { Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(palette.tertiaryLabel).accessibilityHidden(true) }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .listRowBackground(isOpen ? palette.accentWash : palette.surface)
        .listRowSeparatorTint(palette.separator)
        .accessibilityAddTraits(isOpen ? .isSelected : [])
        .accessibilityIdentifier("settings.\(page.rawValue)")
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
            }
        }
        .padding(.vertical, 2)
    }
}

/// Preferred tracker card: who is signed in and how the sync stands, or an invitation.
struct TrackerCard: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @ScaledMetric(relativeTo: .body) var size: CGFloat = 44
    @State var model: TrackingModel?

    var body: some View {
        let sync = services.tracking.sync
        HStack(spacing: 12) {
            Image(systemName: model?.account == nil ? "person.crop.circle.badge.plus" : "arrow.triangle.2.circlepath")
                .font(.system(size: size * 0.46, weight: .semibold))
                .foregroundStyle(palette.onAccent)
                .frame(width: size, height: size)
                .background(palette.accent, in: RoundedRectangle(cornerRadius: size * 0.24, style: .continuous))
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 2) {
                if let model, let account = model.account {
                    Text("Preferred tracker · \(model.preferred.displayName)").font(.headline).foregroundStyle(palette.label)
                    Text(model.signInNeeded ? String(localized: "The sign-in stopped working") : sync.isRunning ? String(localized: "Syncing…") : account.name)
                        .font(.footnote)
                        .foregroundStyle(model.signInNeeded ? palette.danger : palette.secondaryLabel)
                } else {
                    Text("No preferred tracker").font(.headline).foregroundStyle(palette.label)
                    Text("Connect AniList, MyAnimeList and more").font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
            }
        }
        .padding(.vertical, 4)
        .accessibilityElement(children: .combine)
        .task {
            if model == nil { model = TrackingModel(tracking: services.tracking) }
            await model?.load()
        }
    }
}

struct IncognitoRow: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        Toggle(isOn: app.binding({ $0.incognito }, { $0.incognito = $1 })) {
            HStack(spacing: 12) {
                IconTile(systemImage: "eyeglasses", color: SettingsTint.incognito)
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
