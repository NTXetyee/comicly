import SwiftUI

// Updates and Downloads have no data until library refresh and downloads arrive (M2).

struct UpdatesScreen: View {
    var body: some View {
        NavigationStack {
            TabRootScroll(tab: .updates) {
                EmptyStateView(
                    systemImage: "bell",
                    title: "No new chapters",
                    message: "New chapters for titles in your library appear here after a library refresh."
                )
                .padding(.top, 60)
            }
            .navigationTitle("Updates")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct DownloadsScreen: View {
    var body: some View {
        NavigationStack {
            TabRootScroll(tab: .downloads) {
                EmptyStateView(
                    systemImage: "arrow.down.circle",
                    title: "No downloads",
                    message: "Chapters you download, plain or upscaled, are queued here."
                )
                .padding(.top, 60)
            }
            .navigationTitle("Downloads")
            .navigationBarTitleDisplayMode(.inline)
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
