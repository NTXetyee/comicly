import SwiftUI

extension Navigator {
    func path(for tab: AppTab) -> Binding<[AppRoute]> {
        Binding(get: { self.paths[tab] ?? [] }, set: { self.paths[tab] = $0 })
    }

    /// Binding for `TabView(selection:)`; SwiftUI calls the setter on re-taps too.
    var selection: Binding<AppTab> {
        Binding(get: { self.tab }, set: { self.select($0) })
    }
}

/// Invisible marker at the top of a tab's root scroll view.
struct ScrollTopAnchor: View {
    nonisolated static let id = "scroll-top"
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
    @Environment(Navigator.self) var navigator
    @Environment(AppModel.self) var model
    @Environment(\.horizontalSizeClass) var sizeClass

    var body: some View {
        Group {
            if #available(iOS 18, *) {
                AdaptiveTabs(isWide: sizeClass == .regular)
            } else {
                ClassicTabs(isWide: sizeClass == .regular)
            }
        }
        .onChange(of: sizeClass, initial: true) { _, size in
            navigator.hasSidebar = size == .regular
            // Sidebar destinations don't exist in the compact tab bar.
            if size != .regular {
                switch navigator.tab {
                case .updates, .downloads: navigator.openPage(navigator.tab)
                default: break
                }
            }
        }
    }
}

/// iOS 18+: TabView with a search tab. On iPad the bar turns into a sidebar with the folders. An upright iPad's bar has room
/// for three names; a fourth goes behind an arrow. Downloads, History and Settings are in the sidebar, which its first button
/// opens.
@available(iOS 18, *)
private struct AdaptiveTabs: View {
    let isWide: Bool
    @Environment(Navigator.self) var navigator
    /// The sidebar is open and lists the library with its folders.
    @State var listsLibrary = false

    var body: some View {
        TabView(selection: navigator.selection) {
            // While the sidebar lists the library itself, its tab is only in the bar. Left out of the sidebar for good, it
            // would be missing in the bar too.
            Tab("Library", systemImage: "books.vertical", value: AppTab.library) { LibraryScreen() }
                .defaultVisibility(listsLibrary ? .hidden : .automatic, for: .sidebar)
            if isWide {
                Tab("Updates", systemImage: "bell", value: AppTab.updates) { UpdatesScreen() }
                Tab("Downloads", systemImage: "arrow.down.circle", value: AppTab.downloads) { DownloadsScreen() }
                    .defaultVisibility(.hidden, for: .tabBar)
            }
            Tab("Browse", systemImage: "globe", value: AppTab.browse) { BrowseScreen() }
            Tab("History", systemImage: "clock", value: AppTab.history) { HistoryScreen() }
                .defaultVisibility(isWide ? .hidden : .automatic, for: .tabBar)
            Tab("Settings", systemImage: "gear", value: AppTab.settings) { SettingsScreen() }
                .defaultVisibility(isWide ? .hidden : .automatic, for: .tabBar)
            Tab("Search", systemImage: "magnifyingglass", value: AppTab.search, role: .search) { SearchScreen() }
        }
        .tabViewStyle(.sidebarAdaptable)
        .tabViewSidebarHeader { SidebarLibrary(isListed: $listsLibrary) }
        // Choosing a tab closes a sidebar that lies over the page. The list only leaves when that is done, and until then
        // the bar would be without Library.
        .onChange(of: navigator.tab) { if Sidebar.isOverPage { listsLibrary = false } }
        .modifier(MinimizeTabBarOnScroll())
    }
}

/// The library and its folders, first in the sidebar. The folders are no tabs: an opened one would come into the bar at the
/// top as well. They open the library on that folder. Without titles there are no folders to show, and Library is a tab
/// like the others.
@available(iOS 18, *)
private struct SidebarLibrary: View {
    @Binding var isListed: Bool
    @Environment(AppModel.self) var model
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette

    var body: some View {
        if model.libraryCount > 0, !model.folders.isEmpty {
            VStack(alignment: .leading, spacing: 0) {
                Text("Library")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.secondaryLabel)
                    .padding(.bottom, 6)
                    .accessibilityAddTraits(.isHeader)
                if model.preferences.showAllFolder {
                    row(nil, String(localized: "All"), "books.vertical", model.libraryCount).accessibilityIdentifier("sidebar.all")
                }
                ForEach(model.folders) { folder in
                    row(folder.id, folder.name, folder.systemImage, folder.titleCount).accessibilityIdentifier("sidebar.folder")
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .onAppear { isListed = true }
            .onDisappear { isListed = false }
        }
    }

    func row(_ folder: Int64?, _ name: String, _ systemImage: String, _ count: Int) -> some View {
        let isOpen = navigator.tab == .library && navigator.libraryFolder == folder
        return Button {
            navigator.show(folder: folder)
            if Sidebar.isOverPage {
                isListed = false
                Sidebar.close()
            }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: systemImage).frame(width: 24).accessibilityHidden(true)
                Text(name).lineLimit(1)
                Spacer(minLength: 8)
                if count > 0 { Text(count, format: .number).font(.subheadline).foregroundStyle(palette.secondaryLabel) }
            }
            .foregroundStyle(isOpen ? palette.accentText : palette.label)
            .padding(.horizontal, 12)
            .frame(minHeight: 44)
            .background(isOpen ? palette.fill : .clear, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .hoverEffect(.highlight)
        .accessibilityLabel(Text(verbatim: "\(name), \(counted(count, .title))"))
        .accessibilityAddTraits(isOpen ? .isSelected : [])
    }
}

/// SwiftUI has no way to close the sidebar; the system's controller under its tabs does.
@available(iOS 18, *)
@MainActor
private enum Sidebar {
    private static var window: UIWindow? { UIApplication.shared.connectedScenes.compactMap { ($0 as? UIWindowScene)?.keyWindow }.first }

    /// On an upright iPad the sidebar lies over the page, and choosing something closes it. Beside the page it stays.
    static var isOverPage: Bool { window.map { $0.bounds.width < $0.bounds.height } ?? false }

    static func close() {
        guard let tabs = tabs(in: window?.rootViewController) else { return }
        UIView.animate(withDuration: 0.3) { tabs.sidebar.isHidden = true }
    }

    private static func tabs(in controller: UIViewController?) -> UITabBarController? {
        guard let controller else { return nil }
        return controller as? UITabBarController ?? controller.children.lazy.compactMap { tabs(in: $0) }.first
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
    let isWide: Bool
    @Environment(Navigator.self) var navigator

    var body: some View {
        TabView(selection: navigator.selection) {
            LibraryScreen().tabItem { Label("Library", systemImage: "books.vertical") }.tag(AppTab.library)
            if isWide {
                UpdatesScreen().tabItem { Label("Updates", systemImage: "bell") }.tag(AppTab.updates)
                DownloadsScreen().tabItem { Label("Downloads", systemImage: "arrow.down.circle") }.tag(AppTab.downloads)
            }
            BrowseScreen().tabItem { Label("Browse", systemImage: "globe") }.tag(AppTab.browse)
            HistoryScreen().tabItem { Label("History", systemImage: "clock") }.tag(AppTab.history)
            SearchScreen().tabItem { Label("Search", systemImage: "magnifyingglass") }.tag(AppTab.search)
            SettingsScreen().tabItem { Label("Settings", systemImage: "gear") }.tag(AppTab.settings)
        }
    }
}
