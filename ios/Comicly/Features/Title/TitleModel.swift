import Foundation
import Observation

/// Exporting chapters as CBZ: running, then what came of it.
enum ExportState: Equatable, Sendable {
    case running(name: String, chapters: Int, done: Int, total: Int, cancelling: Bool)
    /// Written to a temporary file, for the system's save dialog to take.
    case written(URL)
    case failed(String)
}

/// How a library title stands on the preferred tracker, for the title page.
struct TitleTracking: Equatable, Sendable {
    var signedIn = false
    var preferred = Tracker.aniList
    var entry: TrackedTitle?
    /// A change for it hasn't reached the tracker yet.
    var sending = false

    /// The line under the title's details; nil when there's no account to say anything about.
    var line: String? {
        guard signedIn else { return nil }
        guard let entry else { return String(localized: "Not on \(preferred.displayName)") }
        let name = entry.tracker.displayName
        if entry.removed { return String(localized: "Removed on \(name)") }
        if sending { return String(localized: "\(name) · waiting to send") }
        return entry.progress > 0 ? String(localized: "\(name) · Ch. \(entry.progress) synced") : String(localized: "\(name) · not started")
    }

    static func load(titleID: Int64, client: CoreClient) async throws -> TitleTracking {
        try await client.run { core in
            let preferred = core.preferredTracker()
            let entry = try core.trackerTitle(titleId: titleID)
            var sending = false
            if let entry, !entry.removed { sending = try core.syncQueue(tracker: entry.tracker).contains { $0.mediaId == entry.mediaId } }
            return TitleTracking(signedIn: try core.trackerAccount(tracker: preferred) != nil, preferred: preferred, entry: entry, sending: sending)
        }
    }
}

/// Title page (M1–M5): details, chapters and their actions, library and folders.
@MainActor
@Observable
final class TitleModel {
    let ref: TitleRef
    private(set) var isLoading = true
    /// Why the source couldn't be asked. The page still shows what was saved.
    private(set) var loadError: String?
    /// From the details, or what the library remembers when they can't be loaded.
    private(set) var title: String
    private(set) var coverURL: String?
    private(set) var details: MangaDetails?
    private(set) var sourceName = ""
    /// B11: the source was uninstalled.
    private(set) var sourceMissing = false
    /// Showing stored chapters because the source couldn't be reached.
    private(set) var isOffline = false
    /// Source order: newest first.
    private(set) var rows: [ChapterRow] = []
    private(set) var resume: ResumePoint?
    /// Library id when the title is in the library.
    private(set) var libraryID: Int64?
    /// Folders the title is in (when in the library).
    private(set) var folderIDs: [Int64] = []
    private(set) var inCompletedFolder = false
    private(set) var tracking = TitleTracking()
    private(set) var isWorking = false
    private(set) var export: ExportState?
    /// Chapters picked for the selection bar.
    var selected: Set<String> = []
    var isSelecting = false
    var errorMessage: String?

    @ObservationIgnored private let client: CoreClient?
    @ObservationIgnored private var follower: Follower?
    /// Queue item id to chapter key, for download progress.
    @ObservationIgnored private var queueIDs: [Int64: String] = [:]
    @ObservationIgnored private var exportCancel = CancelFlag()

    init(ref: TitleRef, client: CoreClient?) {
        self.ref = ref
        self.client = client
        title = ref.title
        coverURL = ref.coverURL
        follower = Follower(client) { [weak self] in await self?.handle($0) }
    }

    var isInLibrary: Bool { libraryID != nil }
    /// Made of the reader's own files: nothing to download, and no other source.
    var isOwnFiles: Bool { ref.sourceID == ownFilesID }
    /// Came with a backup of an app whose sources can't be installed here.
    var isFromOtherApp: Bool { sourceMissing && isFromAnotherApp(ref.sourceID) }
    var chapters: [Chapter] { rows.map(\.chapter) }
    /// There is something to show besides an error: details, or what was saved before.
    var hasContent: Bool { details != nil || isInLibrary || !rows.isEmpty }
    var selectedRows: [ChapterRow] { rows.filter { selected.contains($0.id) } }
    var unreadToDownload: Int { sourceMissing || isOwnFiles ? 0 : rows.count { !$0.isRead && $0.canDownload } }
    var allToDownload: Int { sourceMissing || isOwnFiles ? 0 : rows.count(where: \.canDownload) }
    var unreadToUpscale: Int { rows.count { !$0.isRead && canUpscale($0) } }
    var exportable: [ChapterRow] { rows.filter(canExport) }

    /// Without the source only what is already downloaded can be upscaled.
    func canUpscale(_ row: ChapterRow) -> Bool { !isOwnFiles && row.canDownloadUpscaled && (row.downloaded || !sourceMissing) }
    func canDownload(_ rows: [ChapterRow]) -> Bool { !sourceMissing && !isOwnFiles && rows.contains(where: \.canDownload) }
    /// An own file is a file already.
    func canExport(_ row: ChapterRow) -> Bool { !isOwnFiles && opens(row) }
    /// Without the source only downloaded chapters open.
    func opens(_ row: ChapterRow) -> Bool { row.downloaded || (!row.locked && !sourceMissing) }

    /// nil when Start / Continue would lead nowhere.
    var resumeTarget: ResumePoint? {
        guard let resume, !sourceMissing || rows.contains(where: { $0.id == resume.chapter.key && $0.downloaded }) else { return nil }
        return resume
    }

    /// This chapter or one before it (in reading order) is unread: "Mark previous as read" applies.
    func hasUnread(from key: String) -> Bool {
        guard let index = rows.firstIndex(where: { $0.id == key }) else { return false }
        return rows[index...].contains { !$0.isRead }
    }

    /// "Mark as completed" shows on a library title when everything is read but it isn't in Completed yet,
    /// or when the source calls the series completed and Continue is at its last chapter. An ongoing
    /// or paused series' newest chapter isn't its end: being up to date isn't being finished.
    var offersCompleted: Bool {
        guard isInLibrary, !rows.isEmpty else { return false }
        if details?.status == .ongoing || details?.status == .hiatus { return false }
        if rows.allSatisfy(\.isRead) { return !inCompletedFolder }
        let last = rows.max { ($0.chapter.number ?? -.infinity) < ($1.chapter.number ?? -.infinity) }
        return details?.status == .completed && resume?.chapter.key == last?.id
    }

    // MARK: Loading

    /// Loads details and chapters, then records the visit in History (the core skips it in incognito).
    func load() async {
        guard let client else { return }
        isLoading = true
        loadError = nil
        do {
            let result = try await client.title(sourceID: ref.sourceID, key: ref.key)
            await show(result)
        } catch {
            await showStored(error.localizedDescription)
        }
    }

    private func show(_ result: MangaWithChapters) async {
        guard let client else { return }
        let details = result.details
        let (source, key) = (ref.sourceID, ref.key)
        // Some sources give details without a cover; keep the one the library has.
        var cover = details.coverUrl.flatMap { $0.isEmpty ? nil : $0 }
        if cover == nil { cover = await stored()?.coverURL }
        if cover == nil, let id = details.inLibrary { cover = try? await client.run { try $0.titleCoverFallback(titleId: id) } }
        let name = (try? await client.installedSources())?.first { $0.id == source }?.name
        let fresh = await withState(result.chapters.uniqued(by: \.key).map { ChapterRow(chapter: $0) })
        self.details = details
        title = details.title
        coverURL = cover ?? coverURL
        sourceName = isOwnFiles ? String(localized: "Your files") : name ?? source
        sourceMissing = false
        isOffline = false
        rows = fresh
        libraryID = details.inLibrary
        selected.formIntersection(fresh.map(\.id))
        isLoading = false
        // Needs the stored title. Incognito: the core records nothing.
        try? await client.recordOpened(sourceID: source, key: key)
        await loadFolders()
        await loadTracking()
        await pullTracker()
    }

    /// Offline, or the source fails: the chapters stored last time, so downloaded ones still open and
    /// progress still shows.
    private func showStored(_ error: String) async {
        guard let client else { return }
        let (source, key) = (ref.sourceID, ref.key)
        let installed = try? await client.installedSources()
        let chapters = (try? await client.run { try $0.storedChapters(sourceId: source, mangaKey: key) }) ?? []
        let known = await stored()
        let fresh = await withState(chapters.uniqued(by: \.key).map { ChapterRow(chapter: $0) })
        if details == nil, let known { title = known.name }
        coverURL = coverURL ?? known?.coverURL
        sourceName = isOwnFiles ? String(localized: "Your files") : installed?.first { $0.id == source }?.name ?? source
        sourceMissing = !isOwnFiles && installed.map { !$0.contains { $0.id == source } } ?? false
        isOffline = !fresh.isEmpty
        rows = fresh
        libraryID = known?.libraryID
        loadError = error
        isLoading = false
        await loadFolders()
        await loadTracking()
    }

    private struct Stored {
        let name: String
        let coverURL: String?
        let libraryID: Int64?
    }

    /// Name and cover the core remembers from the library or History.
    private func stored() async -> Stored? {
        if let entry = await libraryEntry() { return Stored(name: entry.name, coverURL: entry.coverURL, libraryID: entry.id) }
        let entry = (try? await client?.history(limit: 500))?.first { $0.sourceId == ref.sourceID && $0.key == ref.key }
        return entry.map { Stored(name: $0.title, coverURL: $0.coverUrl, libraryID: nil) }
    }

    private func libraryEntry() async -> LibraryEntry? {
        (try? await client?.library(folderID: nil))?.first { $0.sourceID == ref.sourceID && $0.key == ref.key }
    }

    // MARK: Following changes

    private func handle(_ event: CoreEvent) async {
        switch event {
        case .foldersChanged:
            await loadFolders()
        case .libraryChanged:
            // The title can be added or removed from another tab's copy of this page.
            let id = await libraryEntry()?.id
            if id != libraryID, !isLoading {
                libraryID = id
                await loadFolders()
            }
            await refreshProgress()
            await loadTracking()
        case .historyChanged:
            await refreshProgress()
        case .trackersChanged:
            await refreshProgress()
            await loadTracking()
        case .downloadsChanged, .chapterDownloaded:
            await refreshDownloads()
        case .downloadProgress(let id, let done, let total):
            guard let key = queueIDs[id], total > 0, let index = rows.firstIndex(where: { $0.id == key }) else { return }
            rows[index].downloadFraction = Double(done) / Double(total)
        default:
            break
        }
    }

    /// `rows` with read state, download state and the resume point from the core.
    private func withState(_ rows: [ChapterRow]) async -> [ChapterRow] {
        rows.isEmpty ? rows : await withDownloads(await withProgress(rows))
    }

    /// A failure leaves the rows as they are: the chapters still open.
    private func withProgress(_ rows: [ChapterRow]) async -> [ChapterRow] {
        let (source, key) = (ref.sourceID, ref.key)
        guard let state = try? await client?.run({ (try $0.chapterProgress(sourceId: source, mangaKey: key), try $0.resumePoint(sourceId: source, mangaKey: key)) }) else { return rows }
        let progress = Dictionary(state.0.map { ($0.chapterKey, $0) }) { $1 }
        resume = state.1
        return rows.map {
            var row = $0
            row.progress = progress[row.id]
            row.isResume = row.id == state.1?.chapter.key
            return row
        }
    }

    private func withDownloads(_ rows: [ChapterRow]) async -> [ChapterRow] {
        let (source, key) = (ref.sourceID, ref.key)
        guard let state = try? await client?.run({ core in
            (
                Set(try core.downloadedChapters(sourceId: source, mangaKey: key)),
                try core.upscaledChapters(sourceId: source, mangaKey: key),
                try core.downloads().filter { $0.sourceId == source && $0.mangaKey == key }
            )
        }) else { return rows }
        let scales = Dictionary(state.1.map { ($0.chapterKey, Int($0.scale)) }) { $1 }
        let queue = Dictionary(state.2.map { ($0.chapter.key, $0) }) { $1 }
        queueIDs = Dictionary(state.2.map { ($0.id, $0.chapter.key) }) { $1 }
        return rows.map {
            var row = $0
            let item = queue[row.id]
            row.downloaded = state.0.contains(row.id)
            row.queueState = item?.state
            row.queueUpscale = Int(item?.upscale ?? 0)
            row.upscaledScale = scales[row.id] ?? 0
            row.downloadFraction = item.flatMap { item in item.pageCount.flatMap { $0 > 0 ? Double(item.pagesDone) / Double($0) : nil } }
            return row
        }
    }

    private func refreshProgress() async {
        guard !rows.isEmpty else { return }
        let fresh = Dictionary(await withProgress(rows).map { ($0.id, $0) }) { $1 }
        // Onto the current rows: a download change may have landed meanwhile.
        rows = rows.map {
            var row = $0
            if let new = fresh[row.id] { (row.progress, row.isResume) = (new.progress, new.isResume) }
            return row
        }
    }

    private func refreshDownloads() async {
        guard !rows.isEmpty else { return }
        let fresh = Dictionary(await withDownloads(rows).map { ($0.id, $0) }) { $1 }
        rows = rows.map {
            guard var row = fresh[$0.id] else { return $0 }
            (row.progress, row.isResume) = ($0.progress, $0.isResume)
            return row
        }
    }

    private func loadFolders() async {
        guard let client, let libraryID else {
            folderIDs = []
            inCompletedFolder = false
            return
        }
        folderIDs = (try? await client.titleFolders(titleID: libraryID)) ?? []
        let completed = (try? await client.folders())?.first { $0.statusKey == "completed" }?.id
        inCompletedFolder = completed.map(folderIDs.contains) ?? false
    }

    func loadTracking() async {
        guard let client else { return }
        if let libraryID {
            if let value = try? await TitleTracking.load(titleID: libraryID, client: client) { tracking = value }
        } else {
            tracking = TitleTracking()
        }
    }

    /// Design, sync triggers: opening the title page fetches just this entry from the preferred tracker, so
    /// a change made there shows here at once. Offline or signed out: what the last sync brought.
    private func pullTracker() async {
        guard let client, let libraryID, tracking.signedIn else { return }
        if (try? await client.run { try $0.trackerPullTitle(titleId: libraryID) }) == true {
            await refreshProgress()
            await loadFolders()
        }
    }

    // MARK: Library

    /// The folder new titles go to without asking (owner setting), if it still exists.
    func defaultFolder() async -> Int64? {
        guard let client, let id = try? await client.preferences().defaultFolderID else { return nil }
        return (try? await client.folders())?.contains { $0.id == id } == true ? id : nil
    }

    /// Adds the title with the chosen folders (may be empty: All only).
    func add(folderIDs: [Int64]) async {
        await work { client in
            self.libraryID = try await client.addToLibrary(sourceID: self.ref.sourceID, key: self.ref.key, folderIDs: folderIDs)
            await self.loadFolders()
            await self.loadTracking()
        }
    }

    func setFolders(_ ids: [Int64]) async {
        guard let libraryID else { return }
        await work { client in
            try await client.setTitleFolders(titleID: libraryID, folderIDs: ids)
            await self.loadFolders()
        }
    }

    func remove() async {
        guard let id = libraryID else { return }
        await work { client in
            try await client.removeFromLibrary(titleID: id)
            self.libraryID = nil
            await self.loadFolders()
            await self.loadTracking()
        }
    }

    /// Every chapter read, moved to Completed, sent to the preferred tracker (core).
    func markCompleted() async {
        guard let libraryID else { return }
        await work { client in
            try await client.run { try $0.markTitleCompleted(titleId: libraryID) }
            await self.refreshProgress()
            await self.loadFolders()
        }
    }

    private func work(_ body: (CoreClient) async throws -> Void) async {
        guard let client else { return }
        isWorking = true
        defer { isWorking = false }
        do { try await body(client) } catch { errorMessage = error.localizedDescription }
    }

    // MARK: Chapter actions

    func toggle(_ key: String) { selected.formSymmetricDifference([key]) }
    func selectAll() { selected = Set(rows.map(\.id)) }

    func select(_ key: String) {
        isSelecting = true
        selected = [key]
    }

    func endSelection() {
        isSelecting = false
        selected = []
    }

    /// Oldest first, so the queue follows reading order (the source lists newest first).
    func download(_ rows: [ChapterRow]) async {
        let chapters = rows.filter(\.canDownload).reversed().map(\.chapter)
        let (source, key) = (ref.sourceID, ref.key)
        if !chapters.isEmpty {
            await attempt { try await $0.run { try $0.enqueueDownloads(sourceId: source, mangaKey: key, chapters: chapters) } }
        }
        await refreshDownloads()
    }

    /// Downloads and then upscales; downloaded ones are only upscaled.
    func downloadUpscaled(_ rows: [ChapterRow]) async {
        let chapters = rows.filter(canUpscale).reversed().map(\.chapter)
        let (source, key) = (ref.sourceID, ref.key)
        if !chapters.isEmpty {
            await attempt { try await $0.run { try $0.enqueueUpscaledDownloads(sourceId: source, mangaKey: key, chapters: chapters) } }
        }
        await refreshDownloads()
    }

    func deleteDownloads(_ rows: [ChapterRow]) async {
        let keys = rows.filter(\.downloaded).map(\.id)
        let (source, key) = (ref.sourceID, ref.key)
        if !keys.isEmpty {
            await attempt { try await $0.run { try $0.deleteDownloads(sourceId: source, mangaKey: key, chapterKeys: keys) } }
        }
        await refreshDownloads()
    }

    /// Works in incognito: it's an explicit action.
    func mark(_ rows: [ChapterRow], read: Bool) async {
        let keys = rows.map(\.id)
        let (source, key) = (ref.sourceID, ref.key)
        await attempt { try await $0.run { try $0.markRead(sourceId: source, mangaKey: key, chapterKeys: keys, read: read) } }
        await refreshProgress()
    }

    /// Marks a chapter and every chapter before it (in reading order) as read.
    func markPreviousRead(from key: String) async {
        // The source lists newest first, so the earlier chapters are the ones after it in the list.
        guard let index = rows.firstIndex(where: { $0.id == key }) else { return }
        await mark(Array(rows[index...]), read: true)
    }

    private func attempt(_ body: (CoreClient) async throws -> Void) async {
        guard let client else { return }
        do { try await body(client) } catch { errorMessage = error.localizedDescription }
    }

    // MARK: Export as CBZ

    /// Writes the chapters to a temporary file; the save dialog then moves it where the user wants it.
    func export(_ rows: [ChapterRow]) async {
        guard let client, !rows.isEmpty else { return }
        if case .running = export { return }
        let keys = rows.map(\.id)
        let (source, manga) = (ref.sourceID, ref.key)
        let cancel = CancelFlag()
        exportCancel = cancel
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("export-\(UUID().uuidString)", isDirectory: true)
        do {
            let name = try await client.run { try $0.exportFileName(sourceId: source, mangaKey: manga, chapterKeys: keys) }
            export = .running(name: name, chapters: keys.count, done: 0, total: 0, cancelling: false)
            endSelection()
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let file = folder.appendingPathComponent(name)
            let progress = ExportReporter(cancel: cancel) { [weak self] done, total in
                Task { @MainActor in
                    guard case .running(let name, let chapters, _, _, let cancelling)? = self?.export else { return }
                    self?.export = .running(name: name, chapters: chapters, done: done, total: total, cancelling: cancelling)
                }
            }
            let written = try await client.runSource { try $0.exportCbz(sourceId: source, mangaKey: manga, chapterKeys: keys, dest: file.path, progress: progress) }
            export = written ? .written(file) : nil
            if !written { try? FileManager.default.removeItem(at: folder) }
        } catch {
            try? FileManager.default.removeItem(at: folder)
            // The core reports file problems as database errors.
            let isFile = (error as? CoreFailure).map { $0.kind == .database } ?? true
            export = .failed(isFile ? String(localized: "The file couldn’t be written.") : error.localizedDescription)
        }
    }

    func cancelExport() {
        exportCancel.set()
        if case .running(let name, let chapters, let done, let total, _)? = export {
            export = .running(name: name, chapters: chapters, done: done, total: total, cancelling: true)
        }
    }

    /// The save dialog closed, or the message was read. The temporary file goes in every case.
    func finishExport() {
        if case .written(let file)? = export { try? FileManager.default.removeItem(at: file.deletingLastPathComponent()) }
        if case .running? = export { return }
        export = nil
    }

    // MARK: Folders

    /// Folder ids after toggling `id`: a title is in at most one tracker folder.
    static func toggling(_ id: Int64, in selection: [Int64], folders: [FolderItem]) -> [Int64] {
        if selection.contains(id) { return selection.filter { $0 != id } }
        guard let folder = folders.first(where: { $0.id == id }) else { return selection }
        var next = selection
        if folder.isTrackerFolder {
            let trackerIDs = Set(folders.filter(\.isTrackerFolder).map(\.id))
            next.removeAll { trackerIDs.contains($0) }
        }
        next.append(id)
        return next
    }
}

/// Set from the screen, read on the core's thread.
final class CancelFlag: @unchecked Sendable {
    private let lock = NSLock()
    private var value = false
    var isSet: Bool { lock.withLock { value } }
    func set() { lock.withLock { value = true } }
}

private final class ExportReporter: ExportProgress {
    private let cancel: CancelFlag
    private let report: @Sendable (Int, Int) -> Void

    init(cancel: CancelFlag, report: @escaping @Sendable (Int, Int) -> Void) {
        self.cancel = cancel
        self.report = report
    }

    func progress(pagesDone: UInt32, pageCount: UInt32) -> Bool {
        report(Int(pagesDone), Int(pageCount))
        return !cancel.isSet
    }
}
