import SwiftUI

/// M1/M2. Title details, add to library (folder picker unless a default folder is set), chapters.
struct TitleScreen: View {
    let ref: TitleRef
    @Environment(AppModel.self) var app
    @Environment(\.palette) var palette
    @State var model: TitleModel?
    @State var showsFolderPicker = false
    @State var confirmsRemove = false
    @State var expandsDescription = false
    @State var sourceName: String?

    var body: some View {
        ScrollView {
            if let model {
                switch model.state {
                case .loading:
                    header(details: nil, model: model)
                    ProgressView().padding(.top, 40)
                case .failed(let message):
                    header(details: nil, model: model)
                    EmptyStateView(systemImage: "exclamationmark.triangle", title: "Couldn’t open this title", message: LocalizedStringKey(message)) {
                        SecondaryButton("Try again") { Task { await model.load() } }
                    }
                case .loaded(let details, let chapters):
                    header(details: details, model: model)
                    about(details)
                    chapterList(chapters)
                }
            }
        }
        .themedBackground()
        .navigationTitle(model?.details?.title ?? ref.title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let url = model?.details?.url.flatMap(URL.init(string:)) {
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        ShareLink(item: url) { Label("Share", systemImage: "square.and.arrow.up") }
                        Link(destination: url) { Label("Open in browser", systemImage: "safari") }
                    } label: {
                        Label("More", systemImage: "ellipsis")
                    }
                }
            }
        }
        .task {
            if model == nil { model = TitleModel(ref: ref, client: app.client) }
            sourceName = try? await app.client?.installedSources().first(where: { $0.id == ref.sourceID })?.name
            await model?.load()
        }
        .sheet(isPresented: $showsFolderPicker) {
            if let model {
                FolderPickerSheet(
                    mode: model.isInLibrary ? .edit : .add,
                    initial: model.isInLibrary ? model.folderIDs : []
                ) { ids in
                    Task {
                        if model.isInLibrary { await model.setFolders(ids) } else { await model.add(folderIDs: ids) }
                    }
                }
            }
        }
        .confirmationDialog("Remove from library?", isPresented: $confirmsRemove, titleVisibility: .visible) {
            Button("Remove", role: .destructive) { Task { await model?.remove() } }
        } message: {
            Text("The title leaves every folder. History stays.")
        }
        .errorAlert(Binding(get: { model?.errorMessage }, set: { model?.errorMessage = $0 }))
    }

    func header(details: MangaDetails?, model: TitleModel) -> some View {
        VStack(alignment: .leading, spacing: 16) {
            HStack(alignment: .top, spacing: 16) {
                CoverImage(sourceID: ref.sourceID, url: details?.coverUrl ?? ref.coverURL)
                    .frame(width: 118)
                VStack(alignment: .leading, spacing: 6) {
                    Text(details?.title ?? ref.title)
                        .font(.title2.weight(.bold))
                        .foregroundStyle(palette.label)
                        .accessibilityAddTraits(.isHeader)
                    if let details, !details.authors.isEmpty {
                        Text(details.authors.joined(separator: ", "))
                            .font(.subheadline)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                    if let details {
                        Label(details.status.title, systemImage: details.status.systemImage)
                            .font(.footnote)
                            .foregroundStyle(palette.secondaryLabel)
                    }
                    Text(sourceName ?? ref.sourceID)
                        .font(.footnote)
                        .foregroundStyle(palette.tertiaryLabel)
                }
            }
            if details != nil {
                libraryButton(model)
            }
        }
        .padding(16)
    }

    @ViewBuilder
    func libraryButton(_ model: TitleModel) -> some View {
        if model.isWorking {
            ProgressView().frame(maxWidth: .infinity, minHeight: 50)
        } else if model.isInLibrary {
            Menu {
                Button("Edit folders", systemImage: "folder") { showsFolderPicker = true }
                Button("Remove from library", systemImage: "trash", role: .destructive) { confirmsRemove = true }
            } label: {
                Label("In library", systemImage: "checkmark")
                    .font(.headline)
                    .foregroundStyle(palette.accentText)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(palette.accentWash, in: Capsule())
            }
            .accessibilityIdentifier("title.inLibrary")
        } else {
            Button {
                addToLibrary(model)
            } label: {
                Label("Add to library", systemImage: "plus")
                    .font(.headline)
                    .foregroundStyle(palette.onAccent)
                    .frame(maxWidth: .infinity, minHeight: 50)
                    .background(palette.accent, in: Capsule())
            }
            .buttonStyle(.plain)
            .accessibilityIdentifier("title.add")
        }
    }

    /// Uses the default folder from Settings › Library when set; otherwise asks.
    func addToLibrary(_ model: TitleModel) {
        if let folder = app.preferences.defaultFolderID, app.folder(id: folder) != nil {
            Task { await model.add(folderIDs: [folder]) }
        } else {
            showsFolderPicker = true
        }
    }

    @ViewBuilder
    func about(_ details: MangaDetails) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if let description = details.description, !description.isEmpty {
                Text(description)
                    .font(.subheadline)
                    .foregroundStyle(palette.secondaryLabel)
                    .lineLimit(expandsDescription ? nil : 4)
                    .onTapGesture { withAnimation { expandsDescription.toggle() } }
                    .accessibilityAddTraits(.isButton)
                    .accessibilityHint(expandsDescription ? "Collapses the description" : "Shows the full description")
            }
            if !details.tags.isEmpty {
                FlowLayout(spacing: 6) {
                    ForEach(details.tags, id: \.self) { tag in
                        Text(tag)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(palette.label)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(palette.fill, in: Capsule())
                    }
                }
            }
        }
        .padding(.horizontal, 16)
    }

    func chapterList(_ chapters: [Chapter]) -> some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            Text(chapters.count == 1 ? String(localized: "1 chapter") : String(localized: "\(chapters.count) chapters"))
                .font(.title3.weight(.bold))
                .foregroundStyle(palette.label)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .accessibilityAddTraits(.isHeader)
            ForEach(chapters, id: \.key) { chapter in
                ChapterRow(chapter: chapter)
                Divider().overlay(palette.separator).padding(.leading, 16)
            }
        }
        .padding(.top, 8)
        .padding(.bottom, 24)
    }
}

struct ChapterRow: View {
    let chapter: Chapter
    @Environment(\.palette) var palette

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 3) {
                Text(TitleModel.label(for: chapter))
                    .font(.body)
                    .foregroundStyle(palette.label)
                    .lineLimit(2)
                if !subtitle.isEmpty {
                    Text(subtitle)
                        .font(.footnote)
                        .foregroundStyle(palette.secondaryLabel)
                        .lineLimit(1)
                }
            }
            Spacer()
            if chapter.locked {
                Image(systemName: "lock.fill")
                    .foregroundStyle(palette.tertiaryLabel)
                    .accessibilityLabel("Locked")
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
        .accessibilityElement(children: .combine)
    }

    var subtitle: String {
        var parts: [String] = []
        if let date = chapter.dateUploaded {
            parts.append(Date(timeIntervalSince1970: TimeInterval(date)).formatted(.relative(presentation: .named)))
        }
        if !chapter.scanlators.isEmpty { parts.append(chapter.scanlators.joined(separator: ", ")) }
        return parts.joined(separator: " · ")
    }
}

extension MangaStatus {
    var title: String {
        switch self {
        case .unknown: String(localized: "Unknown status")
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
                    Text("Status")
                } footer: {
                    Text("A title can be in one status folder and any number of your folders.")
                }
                Section("Your folders") {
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
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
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
                Image(systemName: folder.systemImage)
                    .foregroundStyle(palette.secondaryLabel)
                    .frame(width: 26)
                    .accessibilityHidden(true)
                Text(folder.name).foregroundStyle(palette.label)
                Spacer()
                if isOn {
                    Image(systemName: "checkmark").foregroundStyle(palette.accentText).accessibilityHidden(true)
                }
            }
        }
        .themedRow()
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}
