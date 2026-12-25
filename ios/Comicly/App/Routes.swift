import SwiftUI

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
