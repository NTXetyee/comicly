import SwiftUI

// Browse, History, Search, Updates and Downloads have no data until sources arrive (M1/M2).
// Each shows its empty state inside its own NavigationStack, like the finished screens will.

struct BrowseScreen: View {
    @State var upcoming: Upcoming?

    var body: some View {
        NavigationStack {
            TabRootScroll(tab: .browse) {
                EmptyStateView(
                    systemImage: "globe",
                    title: "No sources yet",
                    message: "Comicly ships without sources. Add an Aidoku-compatible source list, then install sources from it."
                ) {
                    Button("Add a source list") { upcoming = .sources }
                        .buttonStyle(PrimaryButtonStyle())
                }
                .padding(.top, 60)
            }
            .navigationTitle("Browse")
            .navigationBarTitleDisplayMode(.inline)
            .sheet(item: $upcoming) { ComingSoonSheet(upcoming: $0) }
        }
    }
}

struct HistoryScreen: View {
    var body: some View {
        NavigationStack {
            TabRootScroll(tab: .history) {
                EmptyStateView(
                    systemImage: "clock",
                    title: "Nothing read yet",
                    message: "Chapters you read show up here, grouped by day, so you can pick up where you left off."
                )
                .padding(.top, 60)
            }
            .navigationTitle("History")
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

struct SearchScreen: View {
    @State var query = ""

    var body: some View {
        NavigationStack {
            TabRootScroll(tab: .search) {
                if query.isEmpty {
                    EmptyStateView(
                        systemImage: "magnifyingglass",
                        title: "Search everything",
                        message: "Search your library, every installed source and your tracker at once. Sources arrive in the next update."
                    )
                    .padding(.top, 60)
                } else {
                    EmptyStateView(
                        systemImage: "magnifyingglass",
                        title: "No results",
                        message: "Nothing matches “\(query)” yet. Install sources to search them."
                    )
                    .padding(.top, 60)
                }
            }
            .navigationTitle("Search")
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $query, prompt: "Titles, authors, sources")
        }
    }
}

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

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView {
                ScrollTopAnchor()
                content
            }
            .themedBackground()
            .onReselect(tab) { proxy.scrollToTop() }
        }
    }
}
