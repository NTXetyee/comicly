import SwiftUI

/// M1–M5. Details, library and tracking, and the chapters. Side by side where there is room for both.
struct TitleScreen: View {
    let ref: TitleRef
    @Environment(AppModel.self) var app
    @Environment(AppServices.self) var services
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    @State var model: TitleModel?
    @State var showsFolders = false
    @State var showsTracking = false
    @State var showsChangeSource = false
    @State var confirmsRemove = false
    @State var width: CGFloat = 0

    var body: some View {
        Group {
            if let model {
                if width >= 900 {
                    HStack(alignment: .top, spacing: 0) {
                        ScrollView { details(model).padding(.vertical, 16) }.frame(width: 380)
                        Divider().ignoresSafeArea()
                        ScrollView { ChapterList(model: model, exportRows: export).padding(.top, 4) }
                    }
                } else {
                    ScrollView {
                        details(model).padding(.top, 16)
                        ChapterList(model: model, exportRows: export)
                    }
                }
            } else {
                Color.clear
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .onGeometryChange(for: CGFloat.self, of: \.size.width) { width = $0 }
        .themedBackground()
        .navigationTitle(model?.isSelecting == true ? String(localized: "\(model?.selected.count ?? 0) selected") : model?.title ?? ref.title)
        .navigationBarTitleDisplayMode(.inline)
        .navigationBarBackButtonHidden(model?.isSelecting == true)
        .toolbar { toolbar }
        .safeAreaInset(edge: .bottom, spacing: 0) { if let model, model.isSelecting { ChapterSelectionBar(model: model, exportRows: export) } }
        .refreshable { await model?.load() }
        .task {
            if model == nil {
                model = TitleModel(ref: ref, client: app.client)
                await model?.load()
            }
        }
        .sheet(isPresented: $showsFolders) {
            if let model {
                FolderPickerSheet(mode: model.isInLibrary ? .edit : .add, initial: model.isInLibrary ? model.folderIDs : []) { ids in
                    Task { if model.isInLibrary { await model.setFolders(ids) } else { await model.add(folderIDs: ids) } }
                }
                .onSheet()
            }
        }
        .sheet(isPresented: $showsTracking, onDismiss: { Task { await model?.loadTracking() } }) {
            if let id = model?.libraryID { TrackingSheet(titleID: id).onSheet() }
        }
        .sheet(isPresented: $showsChangeSource) {
            if let id = model?.libraryID {
                ChangeSourceSheet(titleID: id) { moved in
                    // This page's title is somewhere else now.
                    if navigator.paths[navigator.tab]?.last == .title(ref) { navigator.paths[navigator.tab]?.removeLast() }
                    navigator.push(.title(moved))
                }
                .onSheet()
            }
        }
        .alert("Remove “\(model?.title ?? ref.title)” from your library?", isPresented: $confirmsRemove) {
            Button("Remove", role: .destructive) {
                Task {
                    await model?.remove()
                    // Its files are gone, so there is nothing left to show.
                    if model?.isOwnFiles == true, model?.isInLibrary == false, navigator.paths[navigator.tab]?.last == .title(ref) { navigator.paths[navigator.tab]?.removeLast() }
                }
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(model?.isOwnFiles == true
                ? "It leaves every folder and, once a tracker is connected, your tracker list too. Comicly’s copy of the files is deleted; your own files stay where they are."
                : "It leaves every folder and, once a tracker is connected, your tracker list too. History stays.")
        }
        .modifier(ExportPresenter(model: model))
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }))
    }

    func export(_ rows: [ChapterRow]) { Task { await model?.export(rows) } }

    @ToolbarContentBuilder
    var toolbar: some ToolbarContent {
        if let model, model.isSelecting {
            ToolbarItem(placement: .topBarLeading) { Button("Select all") { model.selectAll() } }
            ToolbarItem(placement: .confirmationAction) { Button("Done") { model.endSelection() }.accessibilityIdentifier("title.endSelection") }
        } else if let model, model.hasContent {
            ToolbarItem(placement: .primaryAction) {
                Menu {
                    if model.unreadToDownload > 0 { Button("Download unread (\(model.unreadToDownload))", systemImage: "arrow.down.circle") { Task { await model.download(model.rows.filter { !$0.isRead }) } } }
                    if model.allToDownload > model.unreadToDownload { Button("Download all", systemImage: "arrow.down.circle.fill") { Task { await model.download(model.rows) } } }
                    if model.unreadToUpscale > 0, services.upscaler.status.canUpscaleDownloads {
                        Button("Download unread upscaled (\(model.unreadToUpscale))", systemImage: "sparkles") { Task { await model.downloadUpscaled(model.rows.filter { !$0.isRead }) } }
                    }
                    if !model.exportable.isEmpty { Button("Export all as CBZ", systemImage: "square.and.arrow.up.on.square") { export(model.exportable) } }
                    Divider()
                    if let url = model.details?.url.flatMap(URL.init(string:)) {
                        ShareLink(item: url) { Label("Share", systemImage: "square.and.arrow.up") }
                        Link(destination: url) { Label("Open in browser", systemImage: "safari") }
                    }
                    if model.isInLibrary {
                        if !model.isOwnFiles, !model.isFromOtherApp { Button("Change source", systemImage: "arrow.left.arrow.right") { showsChangeSource = true } }
                        Button("Remove from library", systemImage: "trash", role: .destructive) { confirmsRemove = true }
                    }
                } label: {
                    Label("More", systemImage: "ellipsis")
                }
                .accessibilityIdentifier("title.more")
            }
        }
    }

    // MARK: Details

    func details(_ model: TitleModel) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top, spacing: 16) {
                CoverImage(sourceID: ref.sourceID, url: model.coverURL).frame(width: width >= 700 ? 150 : 118)
                VStack(alignment: .leading, spacing: 6) {
                    Text(model.title)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(palette.label)
                        .textSelection(.enabled)
                        .accessibilityAddTraits(.isHeader)
                    if let details = model.details {
                        let people = (details.authors + details.artists).uniqued { $0 }
                        if !people.isEmpty || !model.isOwnFiles {
                            Text(people.isEmpty ? String(localized: "Unknown author") : people.joined(separator: ", ")).font(.subheadline).foregroundStyle(palette.secondaryLabel)
                        }
                        LanguageLine(sourceID: ref.sourceID, key: ref.key) {
                            if model.isOwnFiles {
                                Label(model.sourceName, systemImage: "folder").font(.footnote).foregroundStyle(palette.secondaryLabel)
                            } else {
                                Label("\(details.status.title) · \(model.sourceName)", systemImage: details.status.systemImage).font(.footnote).foregroundStyle(palette.secondaryLabel)
                            }
                        }
                    } else if !model.sourceName.isEmpty {
                        Text(model.isFromOtherApp ? String(localized: "Needs a source") : model.sourceMissing ? String(localized: "Source not installed") : model.sourceName).font(.footnote).foregroundStyle(palette.secondaryLabel)
                    }
                    if let line = model.tracking.line {
                        Label(line, systemImage: "arrow.triangle.2.circlepath")
                            .font(.footnote)
                            .foregroundStyle(model.tracking.entry?.removed == true ? palette.danger : palette.accentText)
                    }
                }
                Spacer(minLength: 0)
            }
            if model.hasContent { buttons(model) }
            notices(model)
            if let details = model.details { AboutTitle(details: details) }
        }
        .padding(.horizontal, 16)
    }

    func buttons(_ model: TitleModel) -> some View {
        VStack(spacing: 10) {
            if let resume = model.resumeTarget {
                Button {
                    navigator.read(ReaderRequest(sourceID: ref.sourceID, mangaKey: ref.key, title: model.title, chapterKey: resume.chapter.key))
                } label: {
                    WideLabel(title: resume.label, systemImage: "play.fill", style: .primary)
                }
                .accessibilityIdentifier("title.read")
            }
            HStack(spacing: 10) {
                Button { libraryButton(model) } label: {
                    WideLabel(title: model.isInLibrary ? String(localized: "In library") : String(localized: "Add to library"), systemImage: model.isInLibrary ? "checkmark" : "plus", style: model.isInLibrary ? .wash : .plain)
                }
                .disabled(model.isWorking)
                .accessibilityHint(model.isInLibrary ? "Edits its folders" : "")
                .accessibilityIdentifier(model.isInLibrary ? "title.inLibrary" : "title.add")
                if model.isInLibrary {
                    Button { showsTracking = true } label: {
                        WideLabel(title: String(localized: "Tracking"), systemImage: "arrow.triangle.2.circlepath", style: model.tracking.entry?.removed == false ? .wash : .plain)
                    }
                    .accessibilityIdentifier("title.tracking")
                }
            }
            if model.offersCompleted {
                Button { Task { await model.markCompleted() } } label: { WideLabel(title: String(localized: "Mark as completed"), systemImage: "checkmark.circle", style: .plain) }
                    .disabled(model.isWorking)
            }
        }
        .buttonStyle(.plain)
    }

    /// Uses the default folder from Settings › Library when set; otherwise asks. In the library: its folders.
    func libraryButton(_ model: TitleModel) {
        if model.isInLibrary {
            showsFolders = true
            return
        }
        Task {
            if let folder = await model.defaultFolder() { await model.add(folderIDs: [folder]) } else { showsFolders = true }
        }
    }

    @ViewBuilder
    func notices(_ model: TitleModel) -> some View {
        if let error = model.loadError {
            if !model.hasContent {
                EmptyStateView(systemImage: "exclamationmark.triangle", title: "Couldn’t open this title", message: LocalizedStringKey(error)) {
                    SecondaryButton("Try again") { Task { await model.load() } }
                }
            } else if model.isFromOtherApp {
                Notice(text: "This title came from another app and needs a source. Pick one with Change source; your reading moves with it.", action: "Change source") { showsChangeSource = true }
            } else if model.sourceMissing {
                Notice(text: Edition.hasSources ? "Install the source again to read new chapters. Downloaded chapters still open." : "Add its server again to read new chapters. Downloaded chapters still open.", action: "Go to Browse") { navigator.tab = .browse }
            } else {
                Notice(text: "\(error) \(model.isOffline ? String(localized: "These are the chapters saved last time.") : "")", action: "Try again") { Task { await model.load() } }
            }
        }
    }
}

/// A line that says something about the page, with what can be done about it.
struct Notice: View {
    let text: LocalizedStringKey
    let action: LocalizedStringKey
    let onAction: () -> Void
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            Text(text).font(.footnote).foregroundStyle(palette.secondaryLabel).frame(maxWidth: .infinity, alignment: .leading)
            Button(action, action: onAction).font(.footnote.weight(.semibold)).foregroundStyle(palette.accentText).buttonStyle(.plain)
        }
        .padding(12)
        .background(palette.fill, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

struct WideLabel: View {
    enum Style { case primary, wash, plain }
    let title: String
    let systemImage: String
    let style: Style
    @Environment(\.palette) var palette
    @Environment(\.isEnabled) var isEnabled

    var body: some View {
        Label(title, systemImage: systemImage)
            .font(.headline)
            .lineLimit(2)
            .foregroundStyle(style == .primary ? palette.onAccent : style == .wash ? palette.accentText : palette.label)
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, minHeight: 50)
            .background(style == .primary ? palette.accent : style == .wash ? palette.accentWash : palette.fill, in: Capsule())
            .contentShape(Capsule())
            .opacity(isEnabled ? 1 : 0.5)
    }
}

/// Description and tags, each with one expander.
struct AboutTitle: View {
    let details: MangaDetails
    @Environment(\.palette) var palette
    @State var showsAll = false
    private static let tagsShown = 8

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if let description = details.description, !description.isEmpty {
                Text(description).font(.subheadline).foregroundStyle(palette.secondaryLabel).lineLimit(showsAll ? nil : 4)
            }
            if !details.tags.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(showsAll ? details.tags : Array(details.tags.prefix(Self.tagsShown)), id: \.self) { tag in
                        Text(tag).font(.caption.weight(.medium)).foregroundStyle(palette.label).padding(.horizontal, 10).padding(.vertical, 5).background(palette.fill, in: Capsule())
                    }
                    if !showsAll, details.tags.count > Self.tagsShown {
                        Text("+\(details.tags.count - Self.tagsShown)").font(.caption.weight(.medium)).foregroundStyle(palette.secondaryLabel).padding(.vertical, 5)
                    }
                }
            }
            if (details.description?.count ?? 0) > 220 || details.tags.count > Self.tagsShown {
                Button(showsAll ? "Show less" : "Show more") { showsAll.toggle() }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(palette.accentText)
                    .buttonStyle(.plain)
            }
        }
    }
}

// MARK: Chapters

struct ChapterList: View {
    let model: TitleModel
    let exportRows: ([ChapterRow]) -> Void
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            if model.isLoading, model.rows.isEmpty {
                SlowSpinner(color: palette.secondaryLabel).frame(maxWidth: .infinity).padding(.top, 40)
            } else if model.hasContent {
                Text(model.rows.isEmpty ? String(localized: "No chapters from this source") : counted(model.rows.count, .chapter))
                    .font(.title3.weight(.bold))
                    .foregroundStyle(palette.label)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .accessibilityAddTraits(.isHeader)
                ForEach(model.rows) { row in
                    ChapterItem(row: row, model: model, open: { open(row) }, exportRows: exportRows)
                    Divider().overlay(palette.separator).padding(.leading, 16)
                }
            }
        }
        .padding(.bottom, 24)
    }

    func open(_ row: ChapterRow) {
        if model.isSelecting {
            model.toggle(row.id)
        } else if model.opens(row) {
            navigator.read(ReaderRequest(sourceID: model.ref.sourceID, mangaKey: model.ref.key, title: model.title, chapterKey: row.id))
        } else {
            model.errorMessage = row.locked
                ? String(localized: "This chapter is locked on the source’s site, so it can’t be opened here.")
                : model.isFromOtherApp ? String(localized: "This title needs a source before you can read it. Pick one with Change source.")
                : Edition.hasSources ? String(localized: "Install the source again to read this chapter. Downloaded chapters still open.")
                : String(localized: "Add its server again to read this chapter. Downloaded chapters still open.")
        }
    }
}

struct ChapterItem: View {
    let row: ChapterRow
    let model: TitleModel
    let open: () -> Void
    let exportRows: ([ChapterRow]) -> Void
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette

    var body: some View {
        let isSelected = model.selected.contains(row.id)
        Button(action: open) {
            HStack(spacing: 12) {
                if model.isSelecting {
                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle").font(.title3).foregroundStyle(isSelected ? palette.accentText : palette.tertiaryLabel).accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 3) {
                    Text(row.chapter.displayName).foregroundStyle(row.isRead || !model.opens(row) ? palette.tertiaryLabel : palette.label).lineLimit(2).multilineTextAlignment(.leading)
                    if !note.isEmpty { Text(note).font(.footnote).foregroundStyle(row.isResume || row.pageInProgress != nil ? palette.accentText : palette.secondaryLabel).lineLimit(1) }
                }
                Spacer(minLength: 8)
                state
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
            .frame(minHeight: 56)
            .background(isSelected ? palette.accentWash : .clear)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .contextMenu { if !model.isSelecting { menu } }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityIdentifier("title.chapter")
    }

    var note: String {
        var parts: [String] = []
        if let page = row.pageInProgress {
            parts.append(row.progress?.pageCount.map { String(localized: "Page \(page) of \($0)") } ?? String(localized: "Page \(page)"))
        } else if row.isResume, model.resume?.started == true {
            parts.append(String(localized: "Continue here"))
        }
        if let date = row.chapter.dateUploaded { parts.append(Date(timeIntervalSince1970: TimeInterval(date)).formatted(date: .abbreviated, time: .omitted)) }
        if !row.chapter.scanlators.isEmpty { parts.append(row.chapter.scanlators.joined(separator: ", ")) }
        return parts.joined(separator: " · ")
    }

    @ViewBuilder
    var state: some View {
        HStack(spacing: 8) {
            if row.upscaledScale > 0 {
                Label("\(row.upscaledScale)×", systemImage: "sparkles").font(.caption.weight(.semibold)).accessibilityLabel("Upscaled \(row.upscaledScale)×")
            }
            if row.locked {
                Image(systemName: "lock.fill").accessibilityLabel("Locked")
            } else if let queue = row.queueState {
                switch queue {
                case .downloading, .upscaling:
                    ProgressRing(fraction: row.downloadFraction).accessibilityLabel(queue == .upscaling ? "Downloaded, upscaling" : "Downloading")
                case .paused: Image(systemName: "pause.circle").accessibilityLabel("Download paused")
                case .failed: Image(systemName: "exclamationmark.circle").foregroundStyle(palette.danger).accessibilityLabel("Download failed")
                case .queued: Image(systemName: "clock").accessibilityLabel("Waiting to download")
                case .waitingToUpscale: Image(systemName: "arrow.down.circle.dotted").accessibilityLabel("Downloaded, waiting to upscale")
                }
            } else if row.downloaded {
                Image(systemName: "arrow.down.circle.fill").accessibilityLabel("Downloaded")
            }
        }
        .foregroundStyle(palette.secondaryLabel)
    }

    @ViewBuilder
    var menu: some View {
        let actions = ChapterActions([row], canUpscale: services.upscaler.status.canUpscaleDownloads)
        Button("Select", systemImage: "checkmark.circle") { model.select(row.id) }.accessibilityIdentifier("title.select")
        if actions.markRead { Button("Mark read", systemImage: "checkmark") { Task { await model.mark([row], read: true) } } }
        if actions.markUnread { Button("Mark unread", systemImage: "arrow.uturn.backward") { Task { await model.mark([row], read: false) } } }
        if model.rows.last?.id != row.id, model.hasUnread(from: row.id) {
            Button("Mark this and earlier read", systemImage: "checkmark.rectangle.stack") { Task { await model.markPreviousRead(from: row.id) } }
        }
        if model.canDownload([row]) { Button("Download", systemImage: "arrow.down.circle") { Task { await model.download([row]) } } }
        if actions.downloadUpscaled, model.canUpscale(row) { Button("Download upscaled", systemImage: "sparkles") { Task { await model.downloadUpscaled([row]) } } }
        if model.canExport(row) { Button("Export as CBZ", systemImage: "square.and.arrow.up") { exportRows([row]) } }
        if actions.deleteDownload { Button("Delete download", systemImage: "trash", role: .destructive) { Task { await model.deleteDownloads([row]) } } }
    }
}

struct ProgressRing: View {
    let fraction: Double?
    @Environment(\.palette) var palette

    var body: some View {
        if let fraction {
            ZStack {
                Circle().stroke(palette.fill, lineWidth: 3)
                Circle().trim(from: 0, to: fraction).stroke(palette.accent, style: StrokeStyle(lineWidth: 3, lineCap: .round)).rotationEffect(.degrees(-90))
            }
            .frame(width: 20, height: 20)
            .accessibilityValue(Text(fraction, format: .percent.precision(.fractionLength(0))))
        } else {
            ProgressView().controlSize(.small)
        }
    }
}

struct ChapterSelectionBar: View {
    let model: TitleModel
    let exportRows: ([ChapterRow]) -> Void
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette

    var body: some View {
        let rows = model.selectedRows
        let actions = ChapterActions(rows, canUpscale: services.upscaler.status.canUpscaleDownloads)
        SelectionBar {
            if rows.isEmpty {
                Text("Tap chapters to select them.").font(.subheadline).foregroundStyle(palette.secondaryLabel).padding(.vertical, 14)
            } else {
                if actions.markRead { action("Mark read", "checkmark") { await model.mark(rows, read: true) } }
                if actions.markUnread { action("Mark unread", "arrow.uturn.backward") { await model.mark(rows, read: false) } }
                if model.canDownload(rows) { action("Download", "arrow.down.circle") { await model.download(rows) } }
                if actions.downloadUpscaled, rows.contains(where: model.canUpscale) { action("Download upscaled", "sparkles") { await model.downloadUpscaled(rows) } }
                if rows.contains(where: model.canExport) { BarAction("Export as CBZ", "square.and.arrow.up") { exportRows(rows.filter(model.canExport)) } }
                if actions.deleteDownload { action("Delete download", "trash", isDestructive: true) { await model.deleteDownloads(rows) } }
            }
        }
    }

    /// The selection ends once the rows show the new state.
    func action(_ title: LocalizedStringKey, _ image: String, isDestructive: Bool = false, _ body: @escaping () async -> Void) -> some View {
        BarAction(title, image, isDestructive: isDestructive) {
            Task {
                await body()
                model.endSelection()
            }
        }
    }
}

/// Export as CBZ: progress with Cancel, then the system's save dialog.
struct ExportPresenter: ViewModifier {
    let model: TitleModel?
    @Environment(\.palette) var palette

    var saving: Binding<Bool> {
        Binding(get: { if case .written? = model?.export { true } else { false } }, set: { if !$0 { model?.finishExport() } })
    }

    var file: URL? { if case .written(let url)? = model?.export { url } else { nil } }

    func body(content: Content) -> some View {
        content
            .overlay {
                if case .running(let name, let chapters, let done, let total, let cancelling)? = model?.export {
                    ZStack {
                        Color.black.opacity(0.4).ignoresSafeArea()
                        VStack(alignment: .leading, spacing: 14) {
                            Text("Exporting \(counted(chapters, .chapter))").font(.headline).foregroundStyle(palette.label)
                            Text(name).font(.footnote).foregroundStyle(palette.secondaryLabel).lineLimit(2)
                            if total > 0 { ProgressView(value: Double(done), total: Double(total)).tint(palette.accent) } else { ProgressView().frame(maxWidth: .infinity) }
                            Button(cancelling ? "Cancelling" : "Cancel") { model?.cancelExport() }.disabled(cancelling).frame(maxWidth: .infinity, alignment: .trailing)
                        }
                        .padding(20)
                        .frame(maxWidth: 360)
                        .background(palette.surface, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
                        .padding(24)
                    }
                }
            }
            .fileMover(isPresented: saving, file: file) { _ in model?.finishExport() } onCancellation: { model?.finishExport() }
            .alert("Couldn’t export", isPresented: Binding(get: { if case .failed? = model?.export { true } else { false } }, set: { if !$0 { model?.finishExport() } })) {
                Button("OK", role: .cancel) {}
            } message: {
                if case .failed(let reason)? = model?.export { Text(reason) }
            }
    }
}

extension MangaStatus {
    var title: String {
        switch self {
        case .unknown: String(localized: "Status unknown")
        case .ongoing: String(localized: "Ongoing")
        case .completed: String(localized: "Completed")
        case .cancelled: String(localized: "Cancelled")
        case .hiatus: String(localized: "On hiatus")
        }
    }

    var systemImage: String {
        switch self {
        case .unknown: "questionmark.circle"
        case .ongoing: "clock.arrow.circlepath"
        case .completed: "checkmark.circle"
        case .cancelled: "xmark.circle"
        case .hiatus: "pause.circle"
        }
    }
}

/// M9. Pick folders for a title: one tracker folder at most, any number of custom folders.
struct FolderPickerSheet: View {
    enum Mode { case add, edit }

    let mode: Mode
    let onDone: ([Int64]) -> Void
    @State var selection: [Int64]
    @State var newFolderName = ""
    @State var isCreating = false
    @Environment(AppModel.self) var app
    @Environment(\.dismiss) var dismiss
    @Environment(\.palette) var palette

    init(mode: Mode, initial: [Int64], onDone: @escaping ([Int64]) -> Void) {
        self.mode = mode
        self.onDone = onDone
        self._selection = State(initialValue: initial)
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    ForEach(app.trackerFolders) { folder in row(folder) }
                } header: {
                    Text("Status").listNote()
                } footer: {
                    Text("A title can be in one status folder and any number of your folders.").listNote()
                }
                ListSection("Your folders") {
                    ForEach(app.customFolders) { folder in row(folder) }
                    Button {
                        newFolderName = ""
                        isCreating = true
                    } label: {
                        Label("New folder", systemImage: "folder.badge.plus").foregroundStyle(palette.accentText)
                    }
                    .themedRow()
                }
            }
            .themedList()
            .navigationTitle(mode == .add ? "Add to library" : "Folders")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(mode == .add ? "Add" : "Done") {
                        onDone(selection)
                        dismiss()
                    }
                    .accessibilityIdentifier("folderPicker.done")
                }
            }
            .alert("New folder", isPresented: $isCreating) {
                TextField("Name", text: $newFolderName)
                Button("Create") {
                    let name = newFolderName
                    Task {
                        guard let client = app.client, let folder = try? await client.createFolder(name: name) else { return }
                        await app.handle(.foldersChanged)
                        selection.append(folder.id)
                    }
                }
                Button("Cancel", role: .cancel) {}
            }
        }
        .presentationDetents([.medium, .large])
    }

    func row(_ folder: FolderItem) -> some View {
        let isOn = selection.contains(folder.id)
        return Button {
            selection = TitleModel.toggling(folder.id, in: selection, folders: app.folders)
        } label: {
            HStack(spacing: 12) {
                Image(systemName: folder.systemImage).foregroundStyle(palette.secondaryLabel).frame(width: 26).accessibilityHidden(true)
                Text(folder.name).foregroundStyle(palette.label)
                Spacer()
                if isOn { Image(systemName: "checkmark").foregroundStyle(palette.accentText).accessibilityHidden(true) }
            }
        }
        .themedRow()
        .accessibilityAddTraits(isOn ? .isSelected : [])
        .accessibilityIdentifier("folderPicker.\(folder.statusKey ?? "custom")")
    }
}
