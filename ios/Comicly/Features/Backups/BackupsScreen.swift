import SwiftUI
import UniformTypeIdentifiers

/// T10 Settings › Backups & import.
struct BackupsView: View {
    @Environment(AppServices.self) var services
    @Environment(\.palette) var palette
    @State var model: BackupsModel?
    @State var picksFolder = false
    @State var showsAllUnsourced = false
    @State var showsAllToSend = false

    var body: some View {
        List {
            if let model {
                backUp(model)
                ListSection("Import") { ImportPanel(importer: services.importer) }.themedRow()
                // Also when the search found them all: that is its result.
                if !model.unsourced.isEmpty || services.importer.found ?? 0 > 0 { unsourced(model) }
                if !model.toSend.isEmpty || model.sent != nil { toSend(model) }
            }
        }
        .themedList()
        .navigationTitle("Backups & import")
        .navigationBarTitleDisplayMode(.inline)
        .task {
            services.importer.forgetFound()
            if model == nil { model = BackupsModel(client: services.client, automatic: services.backups) }
            await model?.load()
        }
    }

    // MARK: Back up

    @ViewBuilder
    func backUp(_ model: BackupsModel) -> some View {
        Section {
            Button { Task { await model.save() } } label: {
                RowText(
                    title: "Back up now",
                    note: model.isSaving ? String(localized: "Saving…")
                        : model.savedTo.map { String(localized: "Saved to \($0)") }
                        ?? String(localized: "Library, reading, folders, sources and settings in one file. Not downloads or sign-ins.")
                )
            }
            .buttonStyle(.plain)
            .disabled(model.isSaving)
            .accessibilityIdentifier("backups.now")
            .fileMover(isPresented: Binding(get: { model.written != nil }, set: { if !$0, model.written != nil { model.finishSaving(nil) } }), file: model.written) { model.finishSaving($0) }
            if let error = model.saveError { Problem(error) }
        } header: {
            Text("Back up").listNote()
        }
        .themedRow()
        if let settings = model.settings {
            Section {
                Toggle(isOn: Binding(get: { settings.automatic }, set: { on in Task { await model.setAutomatic(on) } })) {
                    RowText(title: "Automatic backups", note: model.automaticText)
                }
                .accentToggle()
                .accessibilityIdentifier("backups.automatic")
                if settings.automatic {
                    if let error = settings.lastError { Problem(coreText(error)) }
                    Button { picksFolder = true } label: {
                        RowText(
                            title: "Folder for automatic backups",
                            note: model.folderName ?? String(localized: "In the Files app under Comicly. They go when you delete Comicly; pick a folder in iCloud Drive or another app to keep them.")
                        )
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("backups.folder")
                    .fileImporter(isPresented: $picksFolder, allowedContentTypes: [.folder]) { result in
                        if case .success(let url) = result { Task { await model.choose(url) } }
                    }
                    if let name = model.folderName {
                        if model.folderFailed { Problem(String(localized: "Comicly can’t save to “\(name)” any more. Pick the folder again, or another one.")) }
                        Button("Use Comicly’s own folder") { Task { await model.useOwnFolder() } }.foregroundStyle(palette.accentText)
                    }
                }
            }
            .themedRow()
        }
    }

    // MARK: What an import left to do

    @ViewBuilder
    func unsourced(_ model: BackupsModel) -> some View {
        let importer = services.importer, count = model.unsourced.count
        let hint = String(localized: "Comicly searches the sources you have for the same name. Or open a title and use Change source.")
        let found = importer.found.map { $0 == 0 ? String(localized: "None of them were found in your sources.") : plural($0, String(localized: "1 title found."), String(localized: "\($0.formatted()) titles found.")) }
        Section {
            CardHeader(
                title: count > 0 ? plural(count, String(localized: "1 title needs a source"), String(localized: "\(count.formatted()) titles need a source")) : found ?? "",
                text: count == 0 ? nil : importer.isFinding ? importer.progress?.text ?? String(localized: "Looking for them…") : [found, hint].compactMap { $0 }.joined(separator: " "),
                error: importer.findError
            ) {
                if count > 0 { Button("Find sources") { Task { await importer.findSources() } }.disabled(importer.isBusy).accessibilityIdentifier("backups.find") }
            }
            TitleRows(titles: model.unsourced, showsFrom: true, showsAll: $showsAllUnsourced)
        }
        .themedRow()
    }

    @ViewBuilder
    func toSend(_ model: BackupsModel) -> some View {
        let left = model.toSend.count
        Section {
            CardHeader(
                title: left > 0 ? plural(left, String(localized: "1 imported title isn’t up to date on \(model.tracker)"), String(localized: "\(left.formatted()) imported titles aren’t up to date on \(model.tracker)")) : model.tracker,
                text: model.isSending ? String(localized: "Sending…")
                    : model.sent.map { sentText(sent: $0, left: left, tracker: model.tracker) }
                    ?? String(localized: "\(model.tracker) hasn’t been told about them. Sending adds the titles it doesn’t have and raises progress; it never lowers it."),
                error: model.sendError
            ) {
                // What is left after Send needs the user's own choice: sending again would change nothing.
                if left > 0, model.sent == nil { Button("Send") { Task { await model.send() } }.disabled(model.isSending).accessibilityIdentifier("backups.send") }
            }
            TitleRows(titles: model.toSend, showsFrom: false, showsAll: $showsAllToSend)
        }
        .themedRow()
    }
}

/// A row's name with a line about it below.
struct RowText: View {
    let title: LocalizedStringKey
    let note: String
    @Environment(\.palette) var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title).foregroundStyle(palette.label)
            Text(note).font(.footnote).foregroundStyle(palette.secondaryLabel)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }
}

/// What went wrong, under the row it's about.
struct Problem: View {
    let text: String
    @Environment(\.palette) var palette
    init(_ text: String) { self.text = text }
    var body: some View { Text(text).font(.subheadline).foregroundStyle(palette.danger) }
}

private struct CardHeader<Action: View>: View {
    let title: String
    let text: String?
    let error: String?
    @ViewBuilder var action: Action
    @Environment(\.palette) var palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(.headline).foregroundStyle(palette.label).accessibilityAddTraits(.isHeader)
            if let text { Text(text).font(.subheadline).foregroundStyle(palette.secondaryLabel) }
            if let error { Problem(error) }
            action.buttonStyle(.borderless).font(.body.weight(.semibold)).foregroundStyle(palette.accentText)
        }
        .padding(.vertical, 4)
    }
}

/// A few of the titles, until the user asks for all.
private struct TitleRows: View {
    let titles: [UnsourcedTitle]
    let showsFrom: Bool
    @Binding var showsAll: Bool
    @Environment(Navigator.self) var navigator
    @Environment(\.palette) var palette
    private static let few = 5

    var body: some View {
        let shown = showsAll || titles.count <= Self.few + 1 ? titles[...] : titles.prefix(Self.few)
        ForEach(shown, id: \.titleId) { title in
            Button { navigator.push(.title(TitleRef(sourceID: title.sourceId, key: title.key, title: title.name, coverURL: nil))) } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title.name).foregroundStyle(palette.label)
                        let from = title.from.isEmpty && !isFromAnotherApp(title.sourceId) ? title.sourceId : title.from
                        if showsFrom, !from.isEmpty { Text("From \(from)").font(.footnote).foregroundStyle(palette.secondaryLabel) }
                    }
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.right").font(.footnote.weight(.semibold)).foregroundStyle(palette.tertiaryLabel).accessibilityHidden(true)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
        }
        if shown.count < titles.count {
            Button("Show all \(titles.count.formatted())") { showsAll = true }.foregroundStyle(palette.accentText)
        }
    }
}

/// Choose a file, see what's in it, import it, read what happened: all in one place that stays until it's closed.
struct ImportPanel: View {
    @Bindable var importer: BackupImport
    @Environment(\.palette) var palette
    @State var picks = false

    var body: some View {
        Group {
            switch importer.stage {
            case .none, .reading:
                VStack(alignment: .leading, spacing: 8) {
                    Button { picks = true } label: {
                        RowText(
                            title: "Open a backup",
                            note: importer.stage == .reading ? String(localized: "Reading the file…") : String(localized: "From Comicly, Mihon, Tachiyomi, Aidoku or Paperback. You see what’s in it before anything is added.")
                        )
                    }
                    .buttonStyle(.plain)
                    .disabled(importer.isBusy)
                    .accessibilityIdentifier("import.pick")
                    if importer.stage == .reading { ProgressView().frame(maxWidth: .infinity) }
                    if let error = importer.errorMessage { Problem(error) }
                }
            case .preview(let summary): preview(summary)
            case .importing: running
            case .done(let result): done(result)
            }
        }
        // What's in the file decides, not its name.
        .fileImporter(isPresented: $picks, allowedContentTypes: [.item]) { result in
            switch result {
            case .success(let url): Task { await importer.open(url) }
            case .failure: importer.fail(String(localized: "The file couldn’t be opened."))
            }
        }
    }

    func heading(_ text: String) -> some View { Text(text).font(.headline).foregroundStyle(palette.label).accessibilityAddTraits(.isHeader) }

    func lines(_ lines: [String]) -> some View {
        ForEach(lines, id: \.self) { Text($0).font(.subheadline).foregroundStyle(palette.label).fixedSize(horizontal: false, vertical: true) }
    }

    func preview(_ summary: BackupSummary) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            heading(summary.title)
            lines(summary.lines(installedSources: importer.installedSources))
            if summary.hasSettings {
                Toggle("Use the settings in this backup too", isOn: $importer.useSettings).accentToggle().font(.subheadline)
            }
            Text("Importing only adds: nothing leaves your library, and the furthest reading wins. Your tracker isn’t told until you say so.")
                .font(.footnote)
                .foregroundStyle(palette.secondaryLabel)
            if let error = importer.errorMessage { Problem(error) }
            HStack(spacing: 24) {
                Spacer()
                Button("Cancel") { importer.clear() }.foregroundStyle(palette.accentText)
                Button("Import") { Task { await importer.start() } }
                    .buttonStyle(PrimaryButtonStyle())
                    .disabled(importer.isBusy)
                    .accessibilityIdentifier("import.start")
            }
            .buttonStyle(.borderless)
        }
        .padding(.vertical, 6)
    }

    var running: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(importer.isStopping ? String(localized: "Stopping…") : importer.progress?.text ?? String(localized: "Adding titles…")).font(.subheadline).foregroundStyle(palette.label)
            if let progress = importer.progress {
                ProgressView(value: Double(min(progress.done, progress.total)), total: Double(progress.total)).tint(palette.accent)
                HStack {
                    Spacer()
                    Button("Stop") { importer.stop() }.buttonStyle(.borderless).foregroundStyle(palette.accentText).disabled(!importer.canStop)
                }
            } else {
                ProgressView().frame(maxWidth: .infinity)
            }
        }
        .padding(.vertical, 6)
    }

    func done(_ result: ImportResult) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            heading(result.title)
            lines(result.lines)
            ForEach(result.problems, id: \.self) { Problem(coreText($0)) }
            HStack {
                Spacer()
                Button("Close") { importer.clear() }.buttonStyle(.borderless).foregroundStyle(palette.accentText).accessibilityIdentifier("import.close")
            }
        }
        .padding(.vertical, 6)
    }
}
