import Foundation
import Observation

/// Top-level destinations.
enum AppTab: Hashable, Sendable {
    case library
    case updates
    case downloads
    case browse
    case history
    case search
    case settings
}

/// Pages any tab can push.
enum AppRoute: Hashable, Sendable {
    case title(TitleRef)
    /// A source, with a search to start with.
    case source(SourceInfo, query: String?)
    case sourceLists
    /// Library tab pages where there is no sidebar for them.
    case updates
    case downloads
    /// Settings over the page it was opened from.
    case settingsList
    /// Settings as a stack, where it has no room for list and page side by side.
    case settings(SettingsPage)
    case editFolders
    case linkTitles
    case syncCenter
    case licenses
}

/// Selected destination plus re-tap handling (F1): re-tapping the current tab pops it to its root;
/// re-tapping at the root scrolls to the top. Screens jump between tabs through `tab`.
@MainActor
@Observable
final class Navigator {
    var tab: AppTab = .library
    /// Bumped each time the already-selected tab is tapped again.
    private(set) var reselections: [AppTab: Int] = [:]
    /// The folder the library shows; nil is every title.
    var libraryFolder: Int64?
    /// Pages pushed on each tab. For Settings: below the page that is open.
    var paths: [AppTab: [AppRoute]] = [:]
    /// The page open in Settings: beside the list on a wide screen, else pushed on it.
    private(set) var settingsPage: SettingsPage?
    /// The reader, over everything.
    var reader: ReaderRequest?

    /// Opens the reader. A title that came from another app has no source to read from yet: its page says what to do.
    func read(_ request: ReaderRequest) {
        if isFromAnotherApp(request.sourceID) {
            push(.title(TitleRef(sourceID: request.sourceID, key: request.mangaKey, title: request.title ?? "", coverURL: nil)))
        } else {
            reader = request
        }
    }

    /// The title's page is on top of the current tab.
    func isShowing(_ title: TitleRef) -> Bool {
        guard case .title(let shown)? = paths[tab]?.last else { return false }
        return shown.sourceID == title.sourceID && shown.key == title.key
    }

    /// Shows a title in the library, or the library itself, whatever is open.
    func showInLibrary(_ title: TitleRef?) {
        reader = nil
        tab = .library
        paths[.library] = title.map { [.title($0)] } ?? []
    }

    /// Opens the library on a folder.
    func show(folder: Int64?) {
        tab = .library
        paths[.library] = []
        libraryFolder = folder
    }

    /// Opens a page on the current tab.
    func push(_ route: AppRoute) { paths[tab, default: []].append(route) }

    /// Opens a page of Settings from anywhere.
    func open(settings page: SettingsPage, then routes: [AppRoute] = []) {
        tab = .settings
        settingsPage = page
        paths[.settings] = routes
    }

    func choose(settings page: SettingsPage?) {
        settingsPage = page
        paths[.settings] = []
    }

    /// Settings as one stack.
    var settingsStack: [AppRoute] {
        get { (settingsPage.map { [.settings($0)] } ?? []) + (paths[.settings] ?? []) }
        set {
            if case .settings(let page)? = newValue.first {
                settingsPage = page
                paths[.settings] = Array(newValue.dropFirst())
            } else {
                settingsPage = nil
                paths[.settings] = []
            }
        }
    }

    /// The window has the sidebar's destinations (Updates, Downloads) as tabs of their own.
    var hasSidebar = false

    /// Updates or Downloads: a tab on iPad, a page of Library on iPhone.
    func openPage(_ page: AppTab) {
        if hasSidebar {
            tab = page
        } else {
            tab = .library
            paths[.library] = [page == .updates ? .updates : .downloads]
        }
    }

    /// Pops `tab` to its root. Returns false when it was already there.
    @discardableResult
    func popToRoot(_ tab: AppTab) -> Bool {
        guard let path = paths[tab], !path.isEmpty else { return false }
        paths[tab] = []
        return true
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
