import SwiftUI
import Observation

/// S1. Searches every installed source at once.
struct SearchScreen: View {
    var body: some View {
        TabStack(tab: .search) { SearchRoot() }
    }
}

struct SearchRoot: View {
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var model: SearchModel?
    @State var text = ""

    var body: some View {
        TabRootScroll(tab: .search) {
            if let model {
                content(model)
            }
        }
        .navigationTitle("Search")
        .navigationBarTitleDisplayMode(.inline)
        .searchable(text: $text, prompt: "Titles in every source")
        .onSubmit(of: .search) { Task { await model?.search(text) } }
        .onChange(of: text) { _, newValue in
            if newValue.isEmpty { model?.clear() }
        }
        .task {
            if model == nil { model = SearchModel(client: app.client) }
        }
    }

    @ViewBuilder
    func content(_ model: SearchModel) -> some View {
        if model.query.isEmpty {
            EmptyStateView(
                systemImage: "magnifyingglass",
                title: "Search everything",
                message: "Search every installed source at once, your preferred source first."
            )
            .padding(.top, 60)
        } else if !model.hasSources {
            EmptyStateView(
                systemImage: "globe",
                title: "No sources installed",
                message: "Install a source in Browse to search it."
            )
            .padding(.top, 60)
        } else {
            LazyVStack(alignment: .leading, spacing: 20) {
                ForEach(model.results) { result in
                    SourceResultsRow(result: result)
                }
                ForEach(model.pendingSources) { source in
                    HStack(spacing: 10) {
                        Text(source.name).font(.headline).foregroundStyle(palette.label)
                        ProgressView()
                    }
                    .padding(.horizontal, 16)
                    .accessibilityElement(children: .combine)
                    .accessibilityLabel("Searching \(source.name)")
                }
                if !model.isSearching && model.results.allSatisfy({ $0.items.isEmpty }) {
                    EmptyStateView(systemImage: "magnifyingglass", title: "No results", message: "Nothing matches “\(model.query)”.")
                }
            }
            .padding(.vertical, 12)
        }
    }
}

/// One source's results: a header and a horizontal row of covers, or its error.
struct SourceResultsRow: View {
    let result: SourceResults
    @Environment(\.palette) var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(result.sourceName)
                .font(.title3.weight(.bold))
                .foregroundStyle(palette.label)
                .padding(.horizontal, 16)
                .accessibilityAddTraits(.isHeader)
            if let error = result.error {
                Label(error, systemImage: "exclamationmark.triangle")
                    .font(.footnote)
                    .foregroundStyle(palette.danger)
                    .padding(.horizontal, 16)
            } else if result.items.isEmpty {
                Text("No results")
                    .font(.footnote)
                    .foregroundStyle(palette.secondaryLabel)
                    .padding(.horizontal, 16)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    LazyHStack(alignment: .top, spacing: 10) {
                        ForEach(result.items) { item in
                            NavigationLink(value: AppRoute.title(item.ref)) {
                                CoverTile(sourceID: item.sourceId, coverURL: item.coverUrl, title: item.title, titleMode: .below)
                                    .frame(width: 112)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
        }
    }
}
