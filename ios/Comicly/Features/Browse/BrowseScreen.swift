import SwiftUI

/// B1. Installed sources (preferred first, then the user's order), updates and available sources.
struct BrowseScreen: View {
    var body: some View {
        TabStack(tab: .browse) { BrowseRoot() }
    }
}

struct BrowseRoot: View {
    @Environment(AppModel.self) var app
    @Environment(AppServices.self) var services
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: BrowseModel?
    @State var query = ""
    @State var uninstalling: SourceInfo?
    @State var isAddingServer = false
    @State var signingIn: ServerChoice?
    @State var removing: ComicServer?
    @State var isImporting = false
    @State var fileError: String?
    @State var fileSummary: String?
    @AppStorage("browse.language") var language = ""
    @AppStorage("browse.adult") var showsAdult = false

    var body: some View {
        ScrollViewReader { proxy in
            Group {
                if let model, model.isLoaded, model.isEmpty, services.servers.all.isEmpty {
                    TabRootScroll(tab: .browse) {
                        Group {
                            if Edition.hasSources {
                                EmptyStateView(
                                    systemImage: "globe",
                                    title: "No sources yet",
                                    message: "Comicly doesn’t include any sources. Add an Aidoku-compatible source list, or install a source file you have."
                                ) {
                                    Button("Add a source list") { navigator.push(.sourceLists) }
                                        .buttonStyle(PrimaryButtonStyle())
                                    SecondaryButton("Install source files") { isImporting = true }
                                    TextLinkButton("Add Komga server") { isAddingServer = true }
                                }
                            } else {
                                EmptyStateView(systemImage: "server.rack", title: "No server yet", message: "Add a Komga server to read from it here. Your own files go into Library, with +.") {
                                    Button("Add Komga server") { isAddingServer = true }.buttonStyle(PrimaryButtonStyle())
                                }
                            }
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
                if Edition.hasSources {
                    Menu {
                        Button("Add Komga server", systemImage: "server.rack") { isAddingServer = true }.accessibilityIdentifier("browse.addServer")
                        Button("Source lists", systemImage: "list.bullet.rectangle") { navigator.push(.sourceLists) }
                        Button("Install source files", systemImage: "doc.badge.plus") { isImporting = true }
                    } label: {
                        Label("Sources", systemImage: "plus.circle")
                    }
                    .accessibilityIdentifier("browse.add")
                } else {
                    Button("Add Komga server", systemImage: "plus.circle") { isAddingServer = true }.accessibilityIdentifier("browse.addServer")
                }
            }
            SettingsToolbarItem(navigator: navigator)
        }
        .task(id: app.sourcesRevision) {
            if model == nil { model = BrowseModel(client: app.client) }
            await model?.load()
            await services.servers.load()
        }
        .sheet(isPresented: $isAddingServer) { AddServerSheet().onSheet() }
        .sheet(item: $signingIn) { AddServerSheet(server: $0.server).onSheet() }
        .alert(
            removing.map { String(localized: "Remove \(Servers.name($0.url))?") } ?? "",
            isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } })
        ) {
            Button("Remove server", role: .destructive) {
                if let server = removing { Task { await services.servers.remove(server) } }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Its libraries leave Browse. Titles in your library and your history stay.")
        }
        .errorAlert(Binding(get: { services.servers.errorMessage }, set: { services.servers.errorMessage = $0 }))
        .alert(
            uninstalling.map { String(localized: "Uninstall \($0.name)?") } ?? "",
            isPresented: Binding(get: { uninstalling != nil }, set: { if !$0 { uninstalling = nil } })
        ) {
            Button("Uninstall", role: .destructive) {
                if let source = uninstalling { Task { await model?.uninstall(source) } }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Titles in your library and your history stay.")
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

    struct ServerChoice: Identifiable {
        let server: ComicServer
        var id: String { server.url }
    }

    func list(_ model: BrowseModel) -> some View {
        let servers = services.servers.all
        let onServers = Set(servers.flatMap(\.libraries).map(\.id))
        let installed = BrowseModel.filter(model.installed, query: query).filter { !onServers.contains($0.id) }
        let filtered = BrowseModel.filter(model.notInstalled, language: language.isEmpty ? nil : language, adult: showsAdult)
        let available = BrowseModel.filter(filtered, query: query)
        let updates = BrowseModel.filter(model.updates, query: query)
        return List {
            ForEach(servers, id: \.url) { server in
                let libraries = BrowseModel.filter(server.libraries, query: query)
                // A search for a source leaves out servers without one of that name.
                if query.isEmpty || !libraries.isEmpty {
                    ServerSection(server: server, libraries: libraries) { signingIn = ServerChoice(server: server) } remove: { removing = server }
                }
            }
            if Edition.hasSources ? servers.isEmpty || !installed.isEmpty || !model.available.isEmpty : !installed.isEmpty { Section {
                if installed.isEmpty {
                    Text("Install a source below to start browsing.")
                        .foregroundStyle(palette.secondaryLabel)
                        .themedRow()
                }
                ForEach(installed) { source in
                    NavigationLink(value: AppRoute.source(source, query: nil)) {
                        SourceRow(source: source)
                    }
                    .themedRow()
                    .swipeActions {
                        Button("Uninstall", role: .destructive) { uninstalling = source }
                    }
                    .contextMenu {
                        Button(source.preferred ? "Remove as preferred" : "Make preferred source", systemImage: source.preferred ? "star.slash" : "star") {
                            Task { await model.togglePreferred(source) }
                        }
                        Button("Uninstall", systemImage: "trash", role: .destructive) { uninstalling = source }
                    }
                }
            } header: {
                Text("Installed").id(ScrollTopAnchor.id).listNote()
            } }

            if !updates.isEmpty {
                ListSection("Updates") {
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

            if !model.notInstalled.isEmpty {
                Section {
                    if model.languages.count > 1 || model.hasAdult { filters(model) }
                    if available.isEmpty { Text("No sources match.").foregroundStyle(palette.secondaryLabel).themedRow() }
                    ForEach(available) { source in
                        SourceRow(source: source) {
                            SourceActionButton(title: "Install", busy: model.busy.contains(source.id)) {
                                Task { await model.install(source) }
                            }
                            .accessibilityIdentifier("browse.get.\(source.id)")
                        }
                        .themedRow()
                    }
                } header: {
                    Text(available.count == model.notInstalled.count ? "Available from your source lists" : "Available · \(available.count) of \(counted(model.notInstalled.count, .source))").listNote()
                } footer: {
                    Text("Pull down to refresh your source lists.").listNote()
                }
            }
        }
        .themedList()
        .searchField($query, prompt: Text(Edition.hasSources ? "Find a source" : "Find a library"))
        .refreshable {
            await services.servers.refresh()
            await model.refresh()
        }
    }

    func filters(_ model: BrowseModel) -> some View {
        HStack {
            Picker("Language", selection: $language) {
                Text("All languages").tag("")
                ForEach(model.languages, id: \.self) { Text(BrowseModel.languageName($0)).tag($0) }
            }
            .labelsHidden()
            .pickerStyle(.menu)
            Spacer()
            if model.hasAdult { Toggle("18+", isOn: $showsAdult).toggleStyle(.button).buttonBorderShape(.capsule).accessibilityLabel("Show sources with 18+ content") }
        }
        .themedRow()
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
                if !isServerLibrary {
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                        .lineLimit(1)
                }
            }
            Spacer(minLength: 8)
            action
        }
        .padding(.vertical, 2)
    }

    /// It stands under its server's address, and has no language or version.
    var isServerLibrary: Bool { source.id.hasPrefix("komga.") }

    var subtitle: String {
        var parts = [BrowseModel.languageName(source.languages.count == 1 ? source.languages[0] : source.languages.isEmpty ? source.lang : "multi")]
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
