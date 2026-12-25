import SwiftUI

extension View {
    /// Registers the pages every tab can push.
    func appDestinations() -> some View {
        navigationDestination(for: AppRoute.self) { route in
            switch route {
            // Its own page for each title: after Change source another one takes this one's place.
            case .title(let ref): TitleScreen(ref: ref).id(ref)
            case .source(let source, let query): SourceScreen(source: source, query: query)
            case .sourceLists: SourceListsView()
            case .updates: UpdatesPage()
            case .downloads: DownloadsPage()
            case .settings(let page): SettingsDestination(page: page)
            case .editFolders: FoldersEditor()
            case .linkTitles: LinkTitlesScreen()
            case .syncCenter: SyncCenterScreen()
            case .licenses: LicensesView()
            }
        }
    }

    /// Reads as one row for VoiceOver, with a hint where the row leads.
    func themedLinkRow() -> some View { themedRow().accessibilityElement(children: .combine) }
}

/// A tab's navigation stack, bound to `Navigator` so re-tapping the tab pops it to the root.
struct TabStack<Root: View>: View {
    let tab: AppTab
    @ViewBuilder var root: Root
    @Environment(Navigator.self) var navigator

    var body: some View {
        NavigationStack(path: navigator.path(for: tab)) {
            root.appDestinations()
        }
    }
}

/// Root scroll view of a tab: themed background, plus scroll-to-top when the tab is re-tapped.
struct TabRootScroll<Content: View>: View {
    let tab: AppTab
    @ViewBuilder var content: Content
    @Environment(Navigator.self) var navigator

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                ScrollTopAnchor()
                content
            }
            .themedBackground()
            .onReselect(tab) {
                // A re-tap pops pushed pages first; at the root it scrolls to the top.
                if !navigator.popToRoot(tab) { proxy.scrollToTop() }
            }
        }
    }
}
