import SwiftUI

/// Top-level destinations. Folders are their own sidebar destinations on iPad.
enum AppTab: Hashable {
    case library
    case folder(Int64)
    case updates
    case downloads
    case browse
    case history
    case search
    case settings
}

/// Selected destination plus re-tap handling (F1): re-tapping the current tab pops it to its
/// root; re-tapping at the root scrolls to the top. Screens jump between tabs through `tab`.
@MainActor
@Observable
final class Navigator {
    var tab: AppTab = .library
    /// Bumped each time the already-selected tab is tapped again.
    private(set) var reselections: [AppTab: Int] = [:]

    /// Navigation paths of the other tabs (and iPad sidebar folders), keyed by tab.
    private var paths: [AppTab: NavigationPath] = [:]

    func path(for tab: AppTab) -> Binding<NavigationPath> {
        Binding(get: { self.paths[tab] ?? NavigationPath() }, set: { self.paths[tab] = $0 })
    }

    /// Opens a page on the current tab.
    func push(_ route: AppRoute) {
        paths[tab, default: NavigationPath()].append(route)
    }

    /// Pops `tab` to its root. Returns false when it was already there.
    @discardableResult
    func popToRoot(_ tab: AppTab) -> Bool {
        guard let path = paths[tab], !path.isEmpty else { return false }
        paths[tab] = NavigationPath()
        return true
    }

    /// Settings stacks are path-bound so a re-tap can pop them.
    var settingsPath = NavigationPath()
    var settingsDetailPath = NavigationPath()

    /// Binding for `TabView(selection:)`; SwiftUI calls the setter on re-taps too.
    var selection: Binding<AppTab> {
        Binding(get: { self.tab }, set: { self.select($0) })
    }

    func select(_ newTab: AppTab) {
        if newTab == tab {
            reselections[newTab, default: 0] += 1
        } else {
            tab = newTab
        }
    }

    func reselectionCount(_ tab: AppTab) -> Int { reselections[tab, default: 0] }
}

/// Invisible marker at the top of a tab's root scroll view.
struct ScrollTopAnchor: View {
    static let id = "scroll-top"
    var body: some View {
        Color.clear.frame(height: 0).id(Self.id).accessibilityHidden(true)
    }
}

extension View {
    /// Runs `action` when the user re-taps `tab` while it's selected.
    func onReselect(_ tab: AppTab, perform action: @escaping () -> Void) -> some View {
        modifier(ReselectModifier(tab: tab, action: action))
    }
}

private struct ReselectModifier: ViewModifier {
    let tab: AppTab
    let action: () -> Void
    @Environment(Navigator.self) var navigator

    func body(content: Content) -> some View {
        content.onChange(of: navigator.reselectionCount(tab)) { action() }
    }
}

extension ScrollViewProxy {
    func scrollToTop() {
        withAnimation { scrollTo(ScrollTopAnchor.id, anchor: .top) }
    }
}

struct RootView: View {
    @State var navigator = Navigator()

    var body: some View {
        Group {
            if #available(iOS 18, *) {
                AdaptiveTabs()
            } else {
                ClassicTabs()
            }
        }
        .environment(navigator)
    }
}

/// iOS 18+: TabView with a search tab; a sidebar with folders, Updates and Downloads on iPad.
@available(iOS 18, *)
private struct AdaptiveTabs: View {
    @Environment(AppModel.self) var model
    @Environment(Navigator.self) var navigator
    @Environment(\.horizontalSizeClass) var sizeClass

    var body: some View {
        TabView(selection: navigator.selection) {
            Tab("Library", systemImage: "books.vertical", value: AppTab.library) {
                LibraryScreen(sidebarFolder: nil, tab: .library)
            }

            // Folders, Updates and Downloads are sidebar destinations on regular widths only;
            // `defaultVisibility(.hidden, for: .tabBar)` alone still puts them in the iPhone tab bar.
            if sizeClass == .regular {
                TabSection("Folders") {
                    ForEach(model.folders) { folder in
                        Tab(folder.name, systemImage: folder.systemImage, value: AppTab.folder(folder.id)) {
                            LibraryScreen(sidebarFolder: folder.id, tab: .folder(folder.id))
                        }
                        .badge(folder.titleCount)
                    }
                }
                .defaultVisibility(.hidden, for: .tabBar)

                Tab("Updates", systemImage: "bell", value: AppTab.updates) {
                    UpdatesScreen()
                }
                .defaultVisibility(.hidden, for: .tabBar)

                Tab("Downloads", systemImage: "arrow.down.circle", value: AppTab.downloads) {
                    DownloadsScreen()
                }
                .defaultVisibility(.hidden, for: .tabBar)
            }

            Tab("Browse", systemImage: "globe", value: AppTab.browse) {
                BrowseScreen()
            }

            Tab("History", systemImage: "clock", value: AppTab.history) {
                HistoryScreen()
            }

            Tab("Search", systemImage: "magnifyingglass", value: AppTab.search, role: .search) {
                SearchScreen()
            }

            Tab("Settings", systemImage: "gear", value: AppTab.settings) {
                SettingsScreen()
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .modifier(MinimizeTabBarOnScroll())
        .onChange(of: sizeClass) { _, newValue in
            // Sidebar-only destinations don't exist in the compact tab bar.
            if newValue != .regular {
                switch navigator.tab {
                case .folder, .updates, .downloads: navigator.tab = .library
                default: break
                }
            }
        }
        .onChange(of: model.folders) { _, folders in
            // A deleted folder can't stay selected.
            if case .folder(let id) = navigator.tab, !folders.contains(where: { $0.id == id }) {
                navigator.tab = .library
            }
        }
    }
}

private struct MinimizeTabBarOnScroll: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26, *) {
            content.tabBarMinimizeBehavior(.onScrollDown)
        } else {
            content
        }
    }
}

/// iOS 17: classic tab bar. iPad adds Updates and Downloads as tabs.
private struct ClassicTabs: View {
    @Environment(Navigator.self) var navigator
    @Environment(\.horizontalSizeClass) var sizeClass

    var body: some View {
        TabView(selection: navigator.selection) {
            LibraryScreen(sidebarFolder: nil, tab: .library)
                .tabItem { Label("Library", systemImage: "books.vertical") }
                .tag(AppTab.library)
            if sizeClass == .regular {
                UpdatesScreen()
                    .tabItem { Label("Updates", systemImage: "bell") }
                    .tag(AppTab.updates)
                DownloadsScreen()
                    .tabItem { Label("Downloads", systemImage: "arrow.down.circle") }
                    .tag(AppTab.downloads)
            }
            BrowseScreen()
                .tabItem { Label("Browse", systemImage: "globe") }
                .tag(AppTab.browse)
            HistoryScreen()
                .tabItem { Label("History", systemImage: "clock") }
                .tag(AppTab.history)
            SearchScreen()
                .tabItem { Label("Search", systemImage: "magnifyingglass") }
                .tag(AppTab.search)
            SettingsScreen()
                .tabItem { Label("Settings", systemImage: "gear") }
                .tag(AppTab.settings)
        }
    }
}
