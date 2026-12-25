import SwiftUI

/// B1. Installed sources (preferred first, then the user's order), updates and available sources.
struct BrowseScreen: View {
    var body: some View {
        TabStack(tab: .browse) { BrowseRoot() }
    }
}

struct BrowseRoot: View {
    @Environment(AppModel.self) var app
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: BrowseModel?
    @State var query = ""
    @State var uninstalling: SourceInfo?
    @State var isImporting = false
    @State var fileError: String?
    @State var fileSummary: String?

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if let model, model.isLoaded, model.isEmpty {
                    TabRootScroll(tab: .browse) {
                        EmptyStateView(
                            systemImage: "globe",
                            title: "No sources yet",
                            message: "Comicly doesn’t include any sources. Add an Aidoku-compatible source list, or install a source file you have."
                        ) {
                            Button("Add a source list") { navigator.push(.sourceLists) }
                                .buttonStyle(PrimaryButtonStyle())
                            SecondaryButton("Install a source file") { isImporting = true }
                        }
                        .padding(.top, 60)
                    }
                } else if let model {
                    list(model)
                } else {
                    ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity).themedBackground()
                }
            }
            .onReselect(.browse) { if !navigator.popToRoot(.browse) { proxy.scrollToTop() } }
        }
        .navigationTitle("Browse")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    Button("Source lists", systemImage: "list.bullet.rectangle") { navigator.push(.sourceLists) }
                    Button("Install a source file", systemImage: "doc.badge.plus") { isImporting = true }
                } label: {
                    Label("Sources", systemImage: "plus.circle")
                }
            }
        }
        .task(id: app.sourcesRevision) {
            if model == nil { model = BrowseModel(client: app.client) }
            await model?.load()
        }
        .confirmationDialog(
            uninstalling.map { String(localized: "Uninstall \($0.name)?") } ?? "",
            isPresented: Binding(get: { uninstalling != nil }, set: { if !$0 { uninstalling = nil } }),
            titleVisibility: .visible
        ) {
            Button("Uninstall", role: .destructive) {
                if let source = uninstalling { Task { await model?.uninstall(source) } }
            }
        } message: {
            Text("Titles from this source stay in your library and history.")
        }
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }))
        .fileImporter(isPresented: $isImporting, allowedContentTypes: SourcePackage.contentTypes, allowsMultipleSelection: true) { result in
            Task {
                guard let client = app.client else { return }
                do {
                    let urls = try result.get()
                    let summary = await SourcePackage.installAll(urls, client: client)
                    fileSummary = summary.message
                    await model?.load()
                } catch {
                    fileError = error.localizedDescription
                }
            }
        }
        .alert("Source files", isPresented: Binding(get: { fileSummary != nil }, set: { if !$0 { fileSummary = nil } })) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(fileSummary ?? "")
        }
        .errorAlert($fileError)
    }

    func list(_ model: BrowseModel) -> some View {
        let installed = BrowseModel.filter(model.installed, query: query)
        let available = BrowseModel.filter(model.notInstalled, query: query)
        let updates = BrowseModel.filter(model.updates, query: query)
        return List {
            Section {
                if installed.isEmpty {
                    Text("Install a source below to start browsing.")
                        .foregroundStyle(palette.secondaryLabel)
                        .themedRow()
                }
                ForEach(installed) { source in
                    NavigationLink(value: AppRoute.source(source)) {
                        SourceRow(source: source)
                    }
                    .themedRow()
                    .swipeActions {
                        Button("Uninstall", role: .destructive) { uninstalling = source }
                    }
                    .contextMenu {
                        Button(source.preferred ? "Stop preferring" : "Make preferred", systemImage: source.preferred ? "star.slash" : "star") {
                            Task { await model.togglePreferred(source) }
                        }
                        Button("Uninstall", systemImage: "trash", role: .destructive) { uninstalling = source }
                    }
                }
            } header: {
                Text("Installed").id(ScrollTopAnchor.id)
            }

            if !updates.isEmpty {
                Section("Updates") {
                    ForEach(updates) { source in
                        SourceRow(source: source, newVersion: model.available.first(where: { $0.id == source.id })?.version) {
                            SourceActionButton(title: "Update", busy: model.busy.contains(source.id)) {
                                Task { await model.update(source) }
                            }
                        }
                        .themedRow()
                    }
                }
            }

            if !available.isEmpty {
                Section {
                    ForEach(available) { source in
                        SourceRow(source: source) {
                            SourceActionButton(title: "Get", busy: model.busy.contains(source.id)) {
                                Task { await model.install(source) }
                            }
                            .accessibilityIdentifier("browse.get.\(source.id)")
                        }
                        .themedRow()
                    }
                } header: {
                    Text("Available")
                } footer: {
                    Text("Pull down to refresh your source lists.")
                }
            }
        }
        .themedList()
        .searchable(text: $query, prompt: "Search sources")
        .refreshable { await model.refresh() }
    }
}

/// Source row: icon, name (+ Preferred), language · version · host, and an optional action.
struct SourceRow<Action: View>: View {
    let source: SourceInfo
    /// Version offered by the source's list, shown as "v1 → v2" in the Updates section.
    var newVersion: UInt32?
    @ViewBuilder var action: Action
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            SourceIcon(source: source)
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 6) {
                    Text(source.name).foregroundStyle(palette.label)
                    if source.preferred {
                        Label("Preferred", systemImage: "star.fill")
                            .labelStyle(.titleAndIcon)
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(palette.onAccent)
                            .padding(.horizontal, 6).padding(.vertical, 1)
                            .background(palette.accent, in: Capsule())
                    }
                    if source.contentRating != .safe {
                        Text("18+")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(palette.danger)
                    }
                }
                Text(subtitle)
                    .font(.footnote)
                    .foregroundStyle(palette.secondaryLabel)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            action
        }
        .padding(.vertical, 2)
    }

    var subtitle: String {
        var parts = [source.lang == "multi" ? String(localized: "Multi") : source.lang.uppercased()]
        if let newVersion, newVersion != source.version {
            parts.append("v\(source.version) → v\(newVersion)")
        } else {
            parts.append("v\(source.version)")
        }
        if let host = source.baseUrl.flatMap({ URL(string: $0)?.host() }) { parts.append(host) }
        return parts.joined(separator: " · ")
    }
}

extension SourceRow where Action == EmptyView {
    init(source: SourceInfo, newVersion: UInt32? = nil) {
        self.init(source: source, newVersion: newVersion) { EmptyView() }
    }
}

/// Small capsule button ("Get", "Update") with a spinner while busy.
struct SourceActionButton: View {
    let title: LocalizedStringKey
    let busy: Bool
    let action: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        if busy {
            ProgressView().frame(minWidth: 60, minHeight: 32)
        } else {
            Button(action: action) {
                Text(title)
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.accentText)
                    .padding(.horizontal, 16)
                    .frame(minHeight: 32)
                    .background(palette.accentWash, in: Capsule())
            }
            .buttonStyle(.borderless)
        }
    }
}

/// Source icon from its list, or a lettered tile.
struct SourceIcon: View {
    let source: SourceInfo
    var size: CGFloat = 32
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var image: UIImage?

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: size * 0.24, style: .continuous).fill(palette.accentWash)
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Text(source.name.prefix(2).uppercased())
                    .font(.system(size: size * 0.36, weight: .bold))
                    .foregroundStyle(palette.accentText)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: size * 0.24, style: .continuous))
        .accessibilityHidden(true)
        .task(id: source.iconUrl) {
            guard let url = source.iconUrl, let client = app.client else { return }
            image = await ImageLoader.shared.image(client: client, sourceID: source.id, url: url)
        }
    }
}
