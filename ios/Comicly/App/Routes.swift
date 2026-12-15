import SwiftUI

/// A title to open, from wherever it was listed (browse, search, library, history).
struct TitleRef: Hashable, Sendable {
    let sourceID: String
    let key: String
    /// Shown while the details load.
    var title: String
    var coverURL: String?
}

/// Pages any tab can push.
enum AppRoute: Hashable {
    case title(TitleRef)
    case source(SourceInfo)
    case sourceLists
}

extension SourceInfo: @retroactive Identifiable {}

extension MangaSummary: @retroactive Identifiable {
    public var id: String { "\(sourceId)\u{1F}\(key)" }

    var ref: TitleRef { TitleRef(sourceID: sourceId, key: key, title: title, coverURL: coverUrl) }
}

extension SourceResults: @retroactive Identifiable {
    public var id: String { sourceId }
}

extension SourceList: @retroactive Identifiable {
    public var id: String { url }
}

extension HistoryEntry: @retroactive Identifiable {}

extension LibraryEntry {
    var ref: TitleRef { TitleRef(sourceID: sourceID, key: key, title: name, coverURL: coverURL) }
}

extension HistoryEntry {
    var ref: TitleRef { TitleRef(sourceID: sourceId, key: key, title: title, coverURL: coverUrl) }
}

extension View {
    /// Registers the pages every tab can push.
    func appDestinations() -> some View {
        navigationDestination(for: AppRoute.self) { route in
            switch route {
            case .title(let ref): TitleScreen(ref: ref)
            case .source(let source): SourceScreen(source: source)
            case .sourceLists: SourceListsView()
            }
        }
    }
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
