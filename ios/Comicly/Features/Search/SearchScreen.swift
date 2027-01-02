import SwiftUI

/// S1. The library first, then every installed source at once.
struct SearchScreen: View {
    var body: some View { TabStack(tab: .search) { SearchRoot() } }
}

struct SearchRoot: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var model: SearchModel?
    @State var text = ""

    var body: some View {
        TabRootScroll(tab: .search) { if let model { content(model) } }
            .navigationTitle("Search")
            .navigationBarTitleDisplayMode(.inline)
            .searchField($text, prompt: Text("Search library and sources"))
            .onSubmit(of: .search) { Task { await model?.search(text) } }
            .onChange(of: text) { _, newValue in if newValue.isEmpty { model?.clear() } }
            .task { if model == nil { model = SearchModel(client: app.client) } }
    }

    @ViewBuilder
    func content(_ model: SearchModel) -> some View {
        @Bindable var model = model
        if model.query.isEmpty {
            EmptyStateView(systemImage: "magnifyingglass", title: "Search your library and sources", message: "Search looks through your library and every installed source at once, your preferred source first.")
                .padding(.top, 60)
        } else {
            LazyVStack(alignment: .leading, spacing: 20) {
                Picker("Where", selection: $model.scope) { ForEach(SearchScope.allCases) { Text($0.label).tag($0) } }
                    .pickerStyle(.segmented)
                    .frame(maxWidth: 320)
                    .padding(.horizontal, 16)
                if let error = model.errorMessage { Text(error).foregroundStyle(palette.danger).padding(.horizontal, 16) }
                if !model.library.isEmpty { ResultRow(title: String(localized: "In your library"), items: model.library.map { ResultItem(ref: $0.ref, inLibrary: true) }) }
                if model.scope == .all {
                    ForEach(model.sections.filter { !$0.isEmpty }) { SourceResultRow(section: $0, query: model.query) }
                    let nothing = model.sections.filter(\.isEmpty)
                    if !nothing.isEmpty {
                        Text("No results from \(nothing.map(\.source.name).formatted(.list(type: .and)))").font(.footnote).foregroundStyle(palette.secondaryLabel).padding(.horizontal, 16)
                    }
                    if !model.hasSources {
                        Text(Edition.hasSources ? "Install a source from Browse to search beyond your library." : "Add a server in Browse to search beyond your library.").font(.footnote).foregroundStyle(palette.secondaryLabel).padding(.horizontal, 16)
                    }
                } else if model.library.isEmpty, !model.isSearching {
                    EmptyStateView(systemImage: "books.vertical", title: "Nothing found", message: "Nothing in your library matches “\(model.query)”.")
                }
            }
            .padding(.vertical, 12)
        }
    }
}

struct ResultItem: Identifiable {
    let ref: TitleRef
    let inLibrary: Bool
    var id: TitleRef { ref }
}

/// One source's results: a header and a sideways row of covers, or its error.
struct SourceResultRow: View {
    let section: SearchSection
    let query: String
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette

    var body: some View {
        if section.isLoading {
            HStack(spacing: 10) {
                Text(section.source.name).font(.title3.weight(.bold)).foregroundStyle(palette.label)
                ProgressView()
            }
            .padding(.horizontal, 16)
            .accessibilityElement(children: .combine)
            .accessibilityLabel("Searching \(section.source.name)")
        } else if let error = section.error {
            Button { navigator.push(.source(section.source, query: query)) } label: {
                VStack(alignment: .leading, spacing: 4) {
                    Text(section.source.name).font(.title3.weight(.bold)).foregroundStyle(palette.label)
                    Label(error, systemImage: "exclamationmark.triangle").font(.footnote).foregroundStyle(palette.secondaryLabel)
                }
                .padding(.horizontal, 16)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        } else {
            ResultRow(title: section.source.name, items: section.items.map { ResultItem(ref: $0.ref, inLibrary: $0.inLibrary != nil) }) { navigator.push(.source(section.source, query: query)) }
        }
    }
}

struct ResultRow: View {
    let title: String
    let items: [ResultItem]
    var seeAll: (() -> Void)?
    @Environment(\.palette) var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title).font(.title3.weight(.bold)).foregroundStyle(palette.label).accessibilityAddTraits(.isHeader)
                Spacer()
                if let seeAll {
                    Button("See all", action: seeAll).font(.subheadline.weight(.semibold)).foregroundStyle(palette.accentText).buttonStyle(.plain).accessibilityLabel("See all results from \(title)")
                }
            }
            .padding(.horizontal, 16)
            ScrollView(.horizontal, showsIndicators: false) {
                LazyHStack(alignment: .top, spacing: 12) {
                    ForEach(items) { item in
                        NavigationLink(value: AppRoute.title(item.ref)) {
                            CoverTile(sourceID: item.ref.sourceID, coverURL: item.ref.coverURL, title: item.ref.title, titleMode: .below, key: item.ref.key) {
                                if item.inLibrary, seeAll != nil {
                                    Image(systemName: "checkmark").font(.caption2.weight(.bold)).foregroundStyle(palette.onAccent).padding(5).background(palette.accent, in: Circle()).accessibilityLabel("In library")
                                }
                            }
                            .frame(width: 118)
                        }
                        .buttonStyle(.plain)
                        .hoverEffect(.lift)
                        .accessibilityIdentifier("search.result")
                    }
                }
                .padding(.horizontal, 16)
            }
        }
    }
}
