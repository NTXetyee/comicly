import SwiftUI

/// L1–L5 and L12. The folder pills sit under the title; the iPad's sidebar picks the same folders.
struct LibraryScreen: View {
    var body: some View {
        TabStack(tab: .library) { LibraryRoot() }
    }
}

struct LibraryRoot: View {
    @Environment(AppModel.self) var app
    @Environment(AppServices.self) var services
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    /// A model for each folder that was on screen.
    @State var models: [LibraryPage: LibraryModel] = [:]
    @State var showsDisplay = false
    @State var folderChoices: FolderChoiceList?
    @State var removing: [LibraryEntry] = []
    @State var moving: MovingTitles?
    @State var changing: LibraryEntry?

    struct FolderChoiceList: Identifiable { let id = UUID(); let choices: [FolderChoice] }
    struct MovingTitles: Identifiable { let id = UUID(); let ids: [Int64] }

    /// Not while the whole library is empty (owner decision #10).
    var showsFolderRow: Bool { app.libraryCount > 0 }
    /// The folder on screen.
    var model: LibraryModel? { models[LibraryPage(folder: showsFolderRow ? navigator.libraryFolder : nil)] }
    var isSelecting: Bool { model?.isSelecting == true }

    var body: some View {
        content
            .navigationTitle(isSelecting ? String(localized: "\(model?.selected.count ?? 0) selected") : String(localized: "Library"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbar }
            .overlay(alignment: .bottomTrailing) { if !isSelecting { resumeButton } }
            .safeAreaInset(edge: .bottom, spacing: 0) { if isSelecting, let model { selectionBar(model) } }
            .onChange(of: LibraryPage.row(folders: app.folders, showsAll: app.preferences.showAllFolder), initial: true) { _, row in
                // A folder that was deleted, or "All" without its pill: the row's first one instead.
                models = models.filter { row.contains($0.key) || $0.key.folder == nil }
                navigator.libraryFolder = LibraryPage(folder: navigator.libraryFolder).within(row).folder
            }
            .onChange(of: navigator.libraryFolder) { old, _ in models[LibraryPage(folder: old)]?.leave() }
            .sheet(item: $folderChoices) { list in
                FolderChoiceSheet(choices: list.choices) { choices in Task { await model?.apply(choices) } }.onSheet()
            }
            .sheet(item: $moving) { moving in MoveTitlesScreen(titleIDs: moving.ids) { model?.endSelection() }.onSheet() }
            .sheet(item: $changing) { entry in ChangeSourceSheet(titleID: entry.id) { _ in }.onSheet() }
            .alert(
                removing.count == 1 ? "Remove “\(removing[0].name)” from your library?" : "Remove \(counted(removing.count, .title)) from your library?",
                isPresented: Binding(get: { !removing.isEmpty }, set: { if !$0 { removing = [] } })
            ) {
                Button("Remove", role: .destructive) { Task { await model?.remove() } }
                Button("Cancel", role: .cancel) {}
            } message: {
                let copies = removing.contains(where: \.isOwnFile)
                Text(removing.count == 1
                    ? copies ? "It leaves every folder and, once a tracker is connected, your tracker list too. Comicly’s copy of the files is deleted; your own files stay where they are."
                        : "It leaves every folder and, once a tracker is connected, your tracker list too. History stays."
                    : copies ? "They leave every folder and, once a tracker is connected, your tracker list too. Comicly’s copies of your own files are deleted; the files themselves stay where they are."
                        : "They leave every folder and, once a tracker is connected, your tracker list too. History stays.")
            }
            .errorAlert(Binding(get: { model?.message }, set: { model?.message = $0 }), title: "Library")
    }

    @ToolbarContentBuilder
    var toolbar: some ToolbarContent {
        if isSelecting, let model {
            ToolbarItem(placement: .topBarLeading) { Button("Select all") { model.selectAll() }.disabled(model.isWorking) }
            ToolbarItem(placement: .confirmationAction) { Button("Done") { model.endSelection() }.disabled(model.isWorking).accessibilityIdentifier("library.endSelection") }
        } else {
            if services.refresher.isRunning { ToolbarItem(placement: .topBarLeading) { ProgressView().accessibilityLabel("Checking for new chapters") } }
            ToolbarItem(placement: .primaryAction) { AddFilesButton(files: services.ownFiles, folderIDs: navigator.libraryFolder.map { [$0] } ?? []) }
            if app.libraryCount > 0, let model {
                // Beside an upright iPad's bar there is room for two: a third, Settings, would go into a menu.
                ToolbarItem(placement: navigator.hasSidebar ? .topBarLeading : .primaryAction) {
                    Button { showsDisplay.toggle() } label: {
                        Label("Display options", systemImage: model.options.filterCount > 0 ? "line.3.horizontal.decrease.circle.fill" : "line.3.horizontal.decrease.circle")
                    }
                    .accessibilityValue(model.options.filterCount > 0 ? Text("\(model.options.filterCount) filters on") : Text(""))
                    .accessibilityIdentifier("library.display")
                    .popover(isPresented: $showsDisplay) { LibraryDisplayPane(model: model).frame(idealWidth: 360, idealHeight: 520).onSheet() }
                }
            }
            SettingsToolbarItem(navigator: navigator)
            if !navigator.hasSidebar {
                ToolbarItem(placement: .secondaryAction) { Button("Updates", systemImage: "bell") { navigator.push(.updates) } }
                ToolbarItem(placement: .secondaryAction) { Button("Downloads", systemImage: "arrow.down.circle") { navigator.push(.downloads) } }
            }
        }
    }

    @ViewBuilder
    var content: some View {
        if showsFolderRow {
            pages.modifier(BarAbove { pills })
        } else {
            page(nil)
        }
    }

    var pills: some View {
        FolderPillRow(folders: app.folders, showsAll: app.preferences.showAllFolder, allCount: app.libraryCount, selection: navigator.libraryFolder) { id in
            withAnimation { navigator.libraryFolder = id }
        }
        .padding(.vertical, 8)
    }

    /// The folders side by side, as the pills are: a page follows the finger. Not while selecting: a selection belongs to
    /// one folder.
    var pages: some View {
        ScrollView(.horizontal) {
            LazyHStack(spacing: 0) {
                ForEach(LibraryPage.row(folders: app.folders, showsAll: app.preferences.showAllFolder)) { item in
                    page(item.folder).containerRelativeFrame(.horizontal)
                }
            }
            .scrollTargetLayout()
        }
        .scrollTargetBehavior(.paging)
        .scrollPosition(id: shownPage)
        .scrollIndicators(.hidden)
        .scrollDisabled(isSelecting)
        .themedBackground()
        // Every folder is there before a finger pulls it in.
        .task(id: app.folders.map(\.id)) {
            for page in LibraryPage.row(folders: app.folders, showsAll: app.preferences.showAllFolder) where models[page] == nil {
                let model = LibraryModel(client: app.client, folderID: page.folder)
                models[page] = model
                await model.load()
            }
        }
    }

    var shownPage: Binding<LibraryPage?> {
        Binding(get: { LibraryPage(folder: navigator.libraryFolder) }, set: { if let page = $0 { navigator.libraryFolder = page.folder } })
    }

    func page(_ id: Int64?) -> some View {
        ScrollViewReader { proxy in
            ScrollView {
                ScrollTopAnchor()
                VStack(alignment: .leading, spacing: 12) {
                    if let model = models[LibraryPage(folder: id)] {
                        if app.libraryCount > 0 {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(LibraryModel.statusLine(folder: id.flatMap(app.folder(id:)), count: model.items.count, note: model.note))
                                if let status = services.refresher.status { Text(status) }
                            }
                            .font(.footnote)
                            .foregroundStyle(palette.secondaryLabel)
                            .padding(.horizontal, 16)
                        }
                        titles(model)
                    }
                }
                .padding(.top, 8)
                .padding(.bottom, 80)
            }
            .themedBackground()
            .refreshable { await services.refresher.refresh() }
            .onReselect(.library) { if id == navigator.libraryFolder, !navigator.popToRoot(.library) { proxy.scrollToTop() } }
        }
        .task {
            let page = LibraryPage(folder: id)
            if models[page] == nil { models[page] = LibraryModel(client: app.client, folderID: id) }
            await models[page]?.load()
        }
    }

    @ViewBuilder
    func titles(_ model: LibraryModel) -> some View {
        if model.isLoading {
            SlowSpinner(color: palette.secondaryLabel).frame(maxWidth: .infinity).padding(.top, 80)
        } else if app.libraryCount == 0 {
            emptyLibrary
        } else if model.nothingMatches {
            EmptyStateView(systemImage: "line.3.horizontal.decrease.circle", title: "Nothing matches", message: "No titles here pass the filters.") {
                SecondaryButton("Clear filters") { model.clearFilters() }
            }
            .padding(.top, 40)
        } else if model.items.isEmpty {
            EmptyStateView(systemImage: "folder", title: "Nothing in this folder", message: "Titles you add to \(model.selectedFolderID.flatMap(app.folder(id:))?.name ?? "") show up here.").padding(.top, 40)
        } else {
            LibraryTitles(model: model, open: open, menu: menu)
        }
    }

    func open(_ entry: LibraryEntry) {
        if isSelecting {
            model?.toggle(entry.id)
        } else if app.preferences.tapOnCover == .resumeReading {
            navigator.read(ReaderRequest(entry.ref))
        } else {
            navigator.push(.title(entry.ref))
        }
    }

    /// The other way to open it comes first, then what can be done with it.
    @ViewBuilder
    func menu(_ entry: LibraryEntry) -> some View {
        if app.preferences.tapOnCover == .resumeReading {
            Button("Open details", systemImage: "info.circle") { navigator.push(.title(entry.ref)) }
        } else {
            Button("Resume reading", systemImage: "play") { navigator.read(ReaderRequest(entry.ref)) }
        }
        Button("Select", systemImage: "checkmark.circle") { model?.startSelecting(entry.id) }.accessibilityIdentifier("library.select")
        Button("Folders", systemImage: "folder") { act(on: entry) { showFolders() } }
        if !entry.isOwnFile { Button("Change source", systemImage: "arrow.left.arrow.right") { changing = entry } }
        Button("Remove from library", systemImage: "trash", role: .destructive) { act(on: entry) { removing = [entry] } }
    }

    /// One title's action is a selection of one.
    func act(on entry: LibraryEntry, _ action: () -> Void) {
        model?.startSelecting(entry.id)
        model?.isSelecting = false
        action()
    }

    func showFolders() {
        Task {
            let choices = await model?.folderChoices() ?? []
            if !choices.isEmpty { folderChoices = FolderChoiceList(choices: choices) }
        }
    }

    func selectionBar(_ model: LibraryModel) -> some View {
        SelectionBar(isWorking: model.isWorking) {
            if !model.selected.isEmpty {
                BarAction("Folders", "folder") { showFolders() }
                if model.actions.markRead { BarAction("Mark read", "checkmark") { Task { await model.mark(read: true) } } }
                if model.actions.markUnread { BarAction("Mark unread", "arrow.uturn.backward") { Task { await model.mark(read: false) } } }
                if model.actions.download { BarAction("Download unread", "arrow.down.circle") { Task { await model.downloadUnread() } } }
                if model.actions.downloadUpscaled, services.upscaler.status.canUpscaleDownloads {
                    BarAction("Download upscaled", "sparkles") { Task { await model.downloadUnread(upscaled: true) } }
                }
                let movable = model.selectedItems.filter { !$0.isOwnFile }
                if !movable.isEmpty { BarAction("Change source", "arrow.left.arrow.right") { moving = MovingTitles(ids: movable.map(\.id)) } }
                BarAction("Remove", "trash", isDestructive: true) { removing = model.selectedItems }
            } else {
                Text("Tap titles to select them.").font(.subheadline).foregroundStyle(palette.secondaryLabel).padding(.vertical, 14)
            }
        }
    }

    /// Floating Resume button: goes on with the last read title.
    @ViewBuilder
    var resumeButton: some View {
        if app.preferences.resumeButton, let entry = model?.resume {
            Button {
                navigator.read(ReaderRequest(entry.ref, chapterKey: entry.chapterKey))
            } label: {
                Label("Resume", systemImage: "play.fill")
                    .font(.headline)
                    .foregroundStyle(palette.onAccent)
                    .padding(.horizontal, 20)
                    .frame(minHeight: 50)
                    .background(palette.accent, in: Capsule())
                    .shadow(color: .black.opacity(0.25), radius: 8, y: 4)
            }
            .buttonStyle(.plain)
            .hoverEffect(.lift)
            .padding(16)
            .accessibilityLabel("Resume \(entry.title)")
            .accessibilityIdentifier("library.resume")
        }
    }

    var emptyLibrary: some View {
        EmptyStateView(
            systemImage: "books.vertical",
            title: "Your library is empty",
            message: Edition.hasSources ? "Connect a tracker to bring your lists over, or browse sources and add titles yourself." : "Add your own files with +, or read from your Komga server."
        ) {
            Button(Edition.hasSources ? "Browse sources" : "Connect a server") { navigator.tab = .browse }.buttonStyle(PrimaryButtonStyle())
            SecondaryButton("Connect a tracker") { navigator.open(settings: .tracking) }
            TextLinkButton("Import a backup") { navigator.open(settings: .backups) }
        }
        .padding(.top, 40)
    }
}

/// A bar that stays above what scrolls.
struct BarAbove<Bar: View>: ViewModifier {
    @ViewBuilder let bar: Bar
    @Environment(\.palette) var palette

    func body(content: Content) -> some View {
        if #available(iOS 26, *) {
            content.safeAreaBar(edge: .top, spacing: 0) { bar }
        } else {
            content.safeAreaInset(edge: .top, spacing: 0) { bar.background(palette.background) }
        }
    }
}

/// Actions for what is selected, at the bottom of the screen. Only those that apply are there.
struct SelectionBar<Actions: View>: View {
    var isWorking = false
    @ViewBuilder var actions: Actions
    @Environment(\.palette) var palette

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) { actions }.padding(.horizontal, 12)
        }
        .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
        .defaultScrollAnchor(.center)
        .disabled(isWorking)
        .opacity(isWorking ? 0.4 : 1)
        .overlay { if isWorking { ProgressView() } }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 6)
        .background(palette.surface.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) { palette.separator.frame(height: 1) }
    }
}

struct BarAction: View {
    let title: LocalizedStringKey
    let systemImage: String
    var isDestructive = false
    let action: () -> Void
    @Environment(\.palette) var palette

    init(_ title: LocalizedStringKey, _ systemImage: String, isDestructive: Bool = false, action: @escaping () -> Void) {
        (self.title, self.systemImage, self.isDestructive, self.action) = (title, systemImage, isDestructive, action)
    }

    var body: some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: systemImage).font(.title3).frame(height: 24)
                Text(title).font(.caption2.weight(.medium)).lineLimit(1).fixedSize()
            }
            .foregroundStyle(isDestructive ? palette.danger : palette.label)
            .padding(.horizontal, 10)
            .frame(minWidth: 72, minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .hoverEffect(.highlight)
    }
}

/// Horizontally scrolling folder pills: All, then tracker folders, then custom folders.
struct FolderPillRow: View {
    let folders: [FolderItem]
    var showsAll = true
    var allCount = 0
    let selection: Int64?
    let onSelect: (Int64?) -> Void

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    if showsAll { FolderPill(title: String(localized: "All"), count: allCount, isSelected: selection == nil) { onSelect(nil) } }
                    ForEach(folders) { folder in
                        FolderPill(title: folder.name, count: folder.titleCount, isSelected: selection == folder.id) { onSelect(folder.id) }.id(folder.id)
                    }
                }
                .padding(.horizontal, 16)
            }
            .onChange(of: selection) { _, id in if let id { proxy.scrollTo(id) } }
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Folders")
    }
}

struct FolderPill: View {
    let title: String
    let count: Int?
    let isSelected: Bool
    let action: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        Button(action: action) {
            HStack(spacing: 6) {
                Text(title).font(.subheadline.weight(.semibold))
                if let count, count > 0 { CountBadge(count: count, selected: isSelected) }
            }
            .foregroundStyle(isSelected ? palette.onAccent : palette.label)
            .padding(.horizontal, 14)
            .padding(.vertical, 9)
            .frame(minHeight: 40)
            .background(isSelected ? palette.accent : palette.fill, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .hoverEffect(.highlight)
        .accessibilityLabel(count.map { "\(title), \(counted($0, .title))" } ?? title)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

/// Library titles as a cover grid (L1) or a list (L2). Honours cover title, columns and badges.
struct LibraryTitles<Menu: View>: View {
    let model: LibraryModel
    let open: (LibraryEntry) -> Void
    @ViewBuilder var menu: (LibraryEntry) -> Menu
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @Environment(\.dynamicTypeSize) var typeSize
    @State var isUpright = true

    var body: some View {
        Group { if app.preferences.libraryListView { list } else { grid } }
            .background {
                GeometryReader { _ in Color.clear }
                    .onGeometryChange(for: Bool.self) { proxy in
                        // The window's shape, not the device's: Split View and Stage Manager count.
                        let screen = proxy.bounds(of: .scrollView)?.size ?? .zero
                        return screen.width < screen.height
                    } action: { isUpright = $0 }
            }
    }

    var grid: some View {
        let wanted = isUpright ? app.preferences.gridColumnsPortrait : app.preferences.gridColumnsLandscape
        let count = typeSize >= .accessibility1 ? min(wanted, 3) : wanted
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 12, alignment: .top), count: max(count, 1)), spacing: 16) {
            ForEach(model.items) { item in
                Button { open(item) } label: {
                    CoverTile(sourceID: item.sourceID, coverURL: item.coverURL, title: item.name, titleMode: app.preferences.coverTitle, key: model.isSelecting ? nil : item.key) { badges(item) }
                        .overlay { selectionMark(item) }
                }
                .buttonStyle(.plain)
                .hoverEffect(.lift)
                .contextMenu { if !model.isSelecting { menu(item) } }
                .accessibilityLabel(label(item))
                .accessibilityAddTraits(model.selected.contains(item.id) ? .isSelected : [])
                .accessibilityIdentifier("library.tile")
            }
        }
        .padding(.horizontal, 16)
    }

    var list: some View {
        LazyVStack(spacing: 0) {
            ForEach(model.items) { item in
                Button { open(item) } label: {
                    HStack(spacing: 12) {
                        if model.isSelecting { check(model.selected.contains(item.id)) }
                        CoverImage(sourceID: item.sourceID, url: item.coverURL, cornerRadius: 6).frame(width: 48)
                        VStack(alignment: .leading, spacing: 3) {
                            Text(item.name).foregroundStyle(palette.label).lineLimit(2).multilineTextAlignment(.leading)
                            LanguageLine(sourceID: item.sourceID, key: item.key) {
                                Text(source(item)).font(.footnote).foregroundStyle(palette.secondaryLabel)
                            }
                        }
                        Spacer()
                        badges(item)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(model.selected.contains(item.id) ? palette.accentWash : .clear)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .contextMenu { if !model.isSelecting { menu(item) } }
                .accessibilityElement(children: .ignore)
                .accessibilityLabel(label(item))
                .accessibilityAddTraits(model.selected.contains(item.id) ? [.isButton, .isSelected] : .isButton)
                .accessibilityIdentifier("library.tile")
                Divider().overlay(palette.separator).padding(.leading, 76)
            }
        }
    }

    @ViewBuilder
    func selectionMark(_ item: LibraryEntry) -> some View {
        if model.isSelecting {
            let isOn = model.selected.contains(item.id)
            ZStack(alignment: .topLeading) {
                RoundedRectangle(cornerRadius: 10, style: .continuous).strokeBorder(isOn ? palette.accent : .clear, lineWidth: 4)
                check(isOn).padding(8)
            }
        }
    }

    func check(_ isOn: Bool) -> some View {
        Image(systemName: isOn ? "checkmark.circle.fill" : "circle")
            .font(.title2)
            .symbolRenderingMode(.palette)
            .foregroundStyle(isOn ? palette.onAccent : palette.label, isOn ? palette.accent : palette.label)
            .background(Circle().fill(palette.surface.opacity(isOn ? 0 : 0.7)))
            .accessibilityHidden(true)
    }

    @ViewBuilder
    func badges(_ item: LibraryEntry) -> some View {
        let settings = app.preferences
        HStack(spacing: 4) {
            if item.needsSource { symbol("puzzlepiece.extension.fill", palette.danger) }
            else if item.trackerRemoved, model.signedIn { symbol("exclamationmark.triangle.fill", palette.danger) }
            else if settings.badgeTrackerStatus, model.signedIn, !item.tracked { symbol("link.badge.plus", palette.secondaryLabel) }
            if settings.badgeDownloaded, item.downloadedCount > 0 { badge(item.downloadedCount, palette.surface, palette.label) }
            if settings.badgeUnread, item.unreadCount > 0 { badge(item.unreadCount, palette.accent, palette.onAccent) }
        }
    }

    func source(_ item: LibraryEntry) -> String {
        item.needsSource ? String(localized: "Needs a source") : item.isOwnFile ? String(localized: "Your files") : model.sourceNames[item.sourceID] ?? item.sourceID
    }

    func symbol(_ name: String, _ color: Color) -> some View {
        Image(systemName: name).font(.caption2.weight(.bold)).foregroundStyle(color).padding(4).background(palette.surface, in: Capsule())
    }

    func badge(_ value: Int, _ fill: Color, _ text: Color) -> some View {
        Text(value, format: .number)
            .font(.caption2.weight(.bold).monospacedDigit())
            .foregroundStyle(text)
            .padding(.horizontal, 6)
            .padding(.vertical, 3)
            .background(fill, in: Capsule())
    }

    func label(_ item: LibraryEntry) -> String {
        [
            item.name,
            app.languages.name(sourceID: item.sourceID, key: item.key),
            item.unreadCount > 0 ? String(localized: "\(item.unreadCount) unread") : nil,
            item.downloadedCount > 0 ? String(localized: "\(item.downloadedCount) downloaded") : nil,
            item.needsSource ? String(localized: "Needs a source") : nil,
            item.trackerRemoved && model.signedIn ? String(localized: "Removed on your tracker") : nil,
        ].compactMap { $0 }.joined(separator: ", ")
    }
}

/// L3: layout, sorting and filters.
struct LibraryDisplayPane: View {
    let model: LibraryModel
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Picker("Layout", selection: app.binding({ $0.libraryListView }, { $0.libraryListView = $1 })) {
                        Text("Grid").tag(false)
                        Text("List").tag(true)
                    }
                    .pickerStyle(.segmented)
                }
                .themedRow()
                ListSection("Sort by") {
                    Picker("Sort by", selection: option(\.sort)) { ForEach(LibrarySort.allCases) { Text($0.label).tag($0) } }
                        .pickerStyle(.inline)
                        .labelsHidden()
                    Toggle("Reverse order", isOn: option(\.reversed)).accentToggle()
                }
                .themedRow()
                ListSection("Filter") {
                    Toggle("Unread", isOn: option(\.onlyUnread)).accentToggle()
                    Toggle("Downloaded", isOn: option(\.onlyDownloaded)).accentToggle()
                }
                .themedRow()
            }
            .themedList()
            .navigationTitle("Display")
            .navigationBarTitleDisplayMode(.inline)
        }
        .presentationDetents([.medium, .large])
    }

    func option<Value>(_ path: WritableKeyPath<LibraryViewOptions, Value>) -> Binding<Value> {
        Binding(get: { model.options[keyPath: path] }, set: { value in model.setOptions { $0[keyPath: path] = value } })
    }
}

/// Folders for the selected titles: a folder that only some of them are in can be left as it is.
struct FolderChoiceSheet: View {
    @State var choices: [FolderChoice]
    let onDone: ([FolderChoice]) -> Void
    @Environment(AppModel.self) var app
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette
    @State var newName = ""
    @State var isCreating = false

    var body: some View {
        NavigationStack {
            List {
                ListSection("Status") { rows(choices.filter(\.folder.isTrackerFolder)) }
                ListSection("Your folders") {
                    rows(choices.filter { !$0.folder.isTrackerFolder })
                    Button { (newName, isCreating) = ("", true) } label: { Label("New folder", systemImage: "folder.badge.plus").foregroundStyle(palette.accentText) }.themedRow()
                }
            }
            .themedList()
            .navigationTitle("Folders")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        onDone(choices)
                        dismiss()
                    }
                }
            }
            .alert("New folder", isPresented: $isCreating) {
                TextField("Name", text: $newName)
                Button("Create") {
                    let name = newName
                    Task {
                        guard let folder = try? await app.client?.createFolder(name: name) else { return }
                        choices.append(FolderChoice(folder: folder, initial: .none, chosen: .all))
                    }
                }
                Button("Cancel", role: .cancel) {}
            }
        }
        .presentationDetents([.medium, .large])
    }

    func rows(_ choices: [FolderChoice]) -> some View {
        ForEach(choices) { choice in
            Button { self.choices = FolderChoice.toggling(choice.id, in: self.choices) } label: {
                HStack(spacing: 12) {
                    Image(systemName: choice.folder.systemImage).foregroundStyle(palette.secondaryLabel).frame(width: 26).accessibilityHidden(true)
                    Text(choice.folder.name).foregroundStyle(palette.label)
                    Spacer()
                    switch choice.chosen {
                    case .all: Image(systemName: "checkmark").foregroundStyle(palette.accentText)
                    case .some:
                        Text("Some selected titles").font(.footnote).foregroundStyle(palette.secondaryLabel)
                        Image(systemName: "minus").foregroundStyle(palette.accentText)
                    case .none: EmptyView()
                    }
                }
            }
            .themedRow()
            .accessibilityAddTraits(choice.chosen == .all ? .isSelected : [])
        }
    }
}
