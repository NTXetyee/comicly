import Foundation
import Observation

/// What to open in the reader. Without a chapter: where the title was left.
struct ReaderRequest: Hashable, Sendable, Identifiable {
    let sourceID: String
    let mangaKey: String
    var title: String?
    var chapterKey: String?
    var page: Int?

    var id: String { "\(sourceID)\u{1F}\(mangaKey)\u{1F}\(chapterKey ?? "")" }

    init(sourceID: String, mangaKey: String, title: String? = nil, chapterKey: String? = nil, page: Int? = nil) {
        self.sourceID = sourceID
        self.mangaKey = mangaKey
        self.title = title
        self.chapterKey = chapterKey
        self.page = page
    }

    init(_ ref: TitleRef, chapterKey: String? = nil) {
        self.init(sourceID: ref.sourceID, mangaKey: ref.key, title: ref.title.isEmpty ? nil : ref.title, chapterKey: chapterKey)
    }
}

/// Upscaling while reading this title (R3).
struct ReaderUpscale: Equatable, Sendable {
    /// The title's own choice, or what Settings › Upscaling says.
    var choice: TitleUpscale?
    var settings: UpscaleSettings?
    /// What this device can do.
    var status = UpscaleStatus()
    /// The open chapter was downloaded upscaled at this scale (0: it wasn't).
    var chapterScale = 0

    /// The model that runs: the chosen one, or the other where only that can. nil when nothing can.
    var model: UpscaleModel? { choice.flatMap { status.resolve($0.model) } }
    /// Pages are upscaled while reading.
    var active: Bool { choice?.on == true && model != nil && chapterScale == 0 }
}

/// A chapter in the reader's chapter list (R4).
struct ReaderChapterRow: Identifiable, Equatable, Sendable {
    let chapter: Chapter
    var progress: ChapterProgress?
    var downloaded = false
    var upscaled = 0
    var id: String { chapter.key }
}

/// The reader (R1–R5). Chapter order, read state, the resume point and the reading mode come from the
/// core; this keeps the page on screen, reports it as progress, and moves between chapters.
@MainActor
@Observable
final class ReaderModel {
    /// Opening a chapter on this page means its last one.
    static let lastPage = Int.max
    /// Progress is written at most this often while reading; the last page always is.
    static let progressInterval: TimeInterval = 1

    let request: ReaderRequest
    let store: PageStore

    private(set) var mangaTitle = ""
    /// The title's chapters as the source lists them.
    private(set) var chapters: [Chapter] = []
    private(set) var chapter: Chapter?
    private(set) var previous: Chapter?
    private(set) var next: Chapter?
    private(set) var pages: [Page] = []
    /// Counts opened chapters: a new one means new pages, even for the same chapter.
    private(set) var generation = 0
    private(set) var isLoading = true
    private(set) var errorMessage: String?
    private(set) var mode: ReadingMode = .rightToLeft
    private(set) var titleMode: TitleReadingMode = .default
    private(set) var settings = Preferences.default
    /// "Crop borders" is for this title: not for a webtoon, whose pages are one drawing cut into pieces of one width.
    private(set) var cropFits = false
    private(set) var roomForTwo = false
    /// Pages wider than tall (a double spread in one image): they stand alone.
    private(set) var wide: Set<Int> = []
    private(set) var upscale = ReaderUpscale()
    /// "Mark as completed?" is asked for this library title.
    private(set) var askCompleted: Int64?
    private(set) var isClosed = false
    /// Closing leads to the title's page, wherever the reader was opened from.
    private(set) var leadsToTitle = false
    /// The 0-based page on screen (the last page of a spread).
    private(set) var page = 0

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private var upscaler: (any PageUpscaling)?
    @ObservationIgnored private var live: LiveUpscaler?
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var loading: Task<Void, Never>?
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private var scheduling: Task<Void, Never>?
    /// What the upscaled pages on screen were made with.
    @ObservationIgnored private var upscaledWith: (model: UpscaleModel, scale: UInt32)?
    @ObservationIgnored private var reloaded: Set<Int> = []
    /// The source's word on whether the title is still running; asked for at its last chapter.
    @ObservationIgnored private var status: MangaStatus?
    @ObservationIgnored private var completionAsked = false
    @ObservationIgnored private var saving: Task<Void, Never>?
    /// Changed settings that aren't written yet: what is stored is older than what is shown.
    @ObservationIgnored private var unsaved = 0
    /// Progress is written in order, and outlives the screen: the last page is still written after closing.
    @ObservationIgnored private var recording: Task<Void, Never>?
    @ObservationIgnored private var recordedPage = -1
    @ObservationIgnored private var pendingPage = -1
    @ObservationIgnored private var lastRecorded = Date.distantPast
    /// The page the open chapter was asked to start at.
    @ObservationIgnored private var wantedPage = 0

    init(
        client: CoreClient,
        request: ReaderRequest,
        files: PageFiles,
        sizeOf: @escaping @Sendable (URL) -> CGSize?,
        partOf: @escaping @Sendable (URL) -> CGRect? = { _ in nil },
        upscaler: (any PageUpscaling)? = nil,
        now: @escaping () -> Date = Date.init
    ) {
        self.client = client
        self.request = request
        self.upscaler = upscaler
        self.now = now
        mangaTitle = request.title ?? ""
        store = PageStore(files: files, sizeOf: sizeOf, partOf: partOf)
        store.onSize = { [weak self] page, size in
            guard let self, size.width > size.height, !wide.contains(page) else { return }
            wide.insert(page)
        }
        store.onReload = { [weak self] page in
            // What was upscaled from the old image is no good either.
            self?.reloaded.insert(page)
            self?.scheduleUpscaling()
        }
        if let upscaler {
            live = LiveUpscaler(client: client, upscaler: upscaler, files: files) { [weak self] key, file in self?.show(upscaled: file, for: key) }
        }
        follower = Follower(client) { [weak self] event in if event == .settingsChanged { await self?.reloadSettings() } }
        open()
    }

    var doublePage: Bool { SpreadLayout.isDouble(settings.pageLayout, roomForTwo: roomForTwo) }

    /// The paged modes' spreads. The end-of-chapter page (R5) comes after the last one.
    var spreads: [Spread] {
        let text = pages.indices.filter { pages[$0].url == nil }
        return SpreadLayout.spreads(count: pages.count, double: doublePage, alone: wide.union(text))
    }

    // MARK: Opening

    /// Opens the title at the requested chapter, or where it was left. Also the error page's retry.
    func open() {
        loading?.cancel()
        isLoading = true
        errorMessage = nil
        loading = Task {
            await reloadSettings()
            do {
                chapters = try await loadChapters()
                if mangaTitle.isEmpty { Task { await loadName() } }
                if let chapter = chapters.first(where: { $0.key == request.chapterKey }) {
                    try await openChapter(chapter, at: await startPage(request.page, of: chapter))
                } else if let resume = try await call({ try $0.resumePoint(sourceId: $1, mangaKey: $2) }) {
                    try await openChapter(resume.chapter, at: Int(resume.page))
                } else {
                    fail(String(localized: "This title has no chapters yet."))
                }
            } catch {
                if !Task.isCancelled { fail(error.localizedDescription) }
            }
        }
    }

    private func loadChapters() async throws -> [Chapter] {
        let stored = (try? await call { try $0.storedChapters(sourceId: $1, mangaKey: $2) }) ?? []
        let known = request.chapterKey == nil || stored.contains { $0.key == request.chapterKey }
        if !stored.isEmpty, known { return stored }
        return try await client.title(sourceID: request.sourceID, key: request.mangaKey).chapters
    }

    private func startPage(_ wanted: Int?, of chapter: Chapter) async -> Int {
        if let wanted { return wanted }
        // The saved page, unless the chapter was finished.
        let progress = try? await call { try $0.chapterProgress(sourceId: $1, mangaKey: $2) }
        return progress?.first { $0.chapterKey == chapter.key && !$0.read }.map { Int($0.page) } ?? 0
    }

    private func loadName() async {
        let (source, key) = (request.sourceID, request.mangaKey)
        if let entry = try? await client.library(folderID: nil).first(where: { $0.sourceID == source && $0.key == key }) {
            mangaTitle = entry.name
        } else if let entry = try? await client.history(limit: 300).first(where: { $0.sourceId == source && $0.key == key }) {
            mangaTitle = entry.title
        } else {
            await loadDetails()
        }
    }

    private func loadDetails() async {
        guard let details = try? await call({ try $0.mangaDetails(sourceId: $1, key: $2) }) else { return }
        status = details.status
        if mangaTitle.isEmpty { mangaTitle = details.title }
    }

    private func fail(_ message: String) {
        isLoading = false
        errorMessage = message
        pages = []
    }

    /// Opens a chapter of the title (chapter list).
    func go(to chapter: Chapter) {
        if chapter.key != self.chapter?.key || errorMessage != nil { load(chapter, at: nil) }
    }

    func nextChapter() { if let next { load(next, at: 0) } }
    func previousChapter() { if let previous { load(previous, at: 0) } }
    /// Back past the first page: the previous chapter's last one.
    func previousChapterEnd() { if let previous { load(previous, at: Self.lastPage) } }

    /// Try again after a chapter failed to load.
    func retry() {
        // Where it was asked to open: `page` is still the last chapter's while nothing has loaded.
        if let chapter { load(chapter, at: wantedPage) } else { open() }
    }

    private func load(_ chapter: Chapter, at page: Int?) {
        flush()
        loading?.cancel()
        loading = Task {
            do {
                try await openChapter(chapter, at: await startPage(page, of: chapter))
            } catch {
                if !Task.isCancelled { fail(error.localizedDescription) }
            }
        }
    }

    private func openChapter(_ chapter: Chapter, at startPage: Int) async throws {
        try Task.checkCancellation()
        store.open([])
        reloaded = []
        recordedPage = -1
        pendingPage = -1
        wantedPage = startPage
        self.chapter = chapter
        let around = adjacentChapters(chapters: chapters, currentKey: chapter.key)
        previous = around.previous
        next = around.next
        pages = []
        wide = []
        isLoading = true
        errorMessage = nil
        scheduleUpscaling()
        if next == nil, status == nil { Task { await loadDetails() } }
        let scale = await upscaledScales()[chapter.key] ?? 0
        let (source, key) = (request.sourceID, request.mangaKey)
        let pages = try await client.runSource { try $0.pages(sourceId: source, mangaKey: key, chapter: chapter) }
        try Task.checkCancellation()
        guard !pages.isEmpty else { return fail(String(localized: "This chapter has no pages.")) }
        store.open(pages)
        page = min(max(startPage, 0), pages.count - 1)
        self.pages = pages
        upscale.chapterScale = scale
        generation += 1
        isLoading = false
        // Opening a chapter counts: history shows it even before the first turn.
        report(mode.isPaged ? spreads.first { $0.contains(page) }?.last ?? page : page)
    }

    /// A core call about this title.
    private func call<T: Sendable>(_ body: @escaping @Sendable (Core, String, String) throws -> T) async throws -> T {
        let (source, key) = (request.sourceID, request.mangaKey)
        return try await client.run { try body($0, source, key) }
    }

    // MARK: Mode and settings

    private func reloadSettings() async {
        // On an error: keep reading with what we have.
        if let value = try? await client.preferences(), unsaved == 0 { settings = value }
        if let value = try? await call({ try $0.titleReadingMode(sourceId: $1, mangaKey: $2) }) { titleMode = value }
        if let value = try? await call({ try $0.effectiveReadingMode(sourceId: $1, mangaKey: $2) }) { mode = value }
        cropFits = (try? await call { try $0.cropFits(sourceId: $1, mangaKey: $2) }) ?? cropFits
        applyCrop()
        upscale.settings = (try? await client.run { try $0.upscaleSettings() }) ?? upscale.settings
        upscale.choice = (try? await call { try $0.titleUpscale(sourceId: $1, mangaKey: $2) }) ?? upscale.choice
        upscale.status = upscaler?.status ?? upscale.status
        scheduleUpscaling()
    }

    private func applyCrop() { store.setCrop(settings.cropBorders && cropFits) }

    /// The title's own reading mode. The page on screen stays.
    func setTitleMode(_ mode: TitleReadingMode) {
        Task {
            try? await call { try $0.setTitleReadingMode(sourceId: $1, mangaKey: $2, mode: mode) }
            await reloadSettings()
        }
    }

    /// Changes a reader setting; it applies to every title.
    func changeSettings(_ change: @escaping (inout Preferences) -> Void) {
        change(&settings)
        applyCrop()
        // One after the other: of two quick changes the later one has to win.
        let before = saving
        unsaved += 1
        saving = Task {
            await before?.value
            if var stored = try? await client.preferences() {
                change(&stored)
                try? await client.setPreferences(stored)
            }
            unsaved -= 1
            await reloadSettings()
        }
    }

    /// The window has room for two pages side by side (an iPad in landscape).
    func setRoomForTwo(_ room: Bool) { if roomForTwo != room { roomForTwo = room } }

    // MARK: Upscaling

    /// The device was tested, or upscaling stopped.
    func upscalerChanged() {
        guard let upscaler, upscale.status != upscaler.status else { return }
        upscale.status = upscaler.status
        scheduleUpscaling()
    }

    /// The title's own choice (R3); it stays with the title.
    func setUpscale(_ choice: TitleUpscale) {
        upscale.choice = choice
        scheduleUpscaling()
        Task {
            do {
                try await call { try $0.setTitleUpscale(sourceId: $1, mangaKey: $2, upscale: choice) }
            } catch {
                await reloadSettings()
            }
        }
    }

    /// The page on screen first, then the ones ahead. Pages already upscaled another way go back to their originals.
    private func scheduleUpscaling() {
        guard let live else { return }
        scheduling?.cancel()
        guard upscale.active, let chapter, let choice = upscale.choice, let model = upscale.model, !pages.isEmpty else {
            live.schedule([])
            store.clearUpscaled()
            upscaledWith = nil
            return
        }
        if upscaledWith?.model != model || upscaledWith?.scale != choice.scale {
            store.clearUpscaled()
            upscaledWith = (model, choice.scale)
        }
        let spread = mode.isPaged ? spreads.first { $0.contains(page) } : nil
        let current = UInt32(spread?.first ?? page)
        let ahead = (upscale.settings?.pagesAhead ?? 3) + (spread?.second != nil ? 1 : 0)
        let skip = Int(upscale.settings?.skipTallerThan ?? 0)
        let (pages, count) = (pages, UInt32(pages.count))
        let (source, key) = (request.sourceID, request.mangaKey)
        scheduling = Task {
            let order = (try? await client.run { $0.upscaleOrder(current: current, count: count, ahead: ahead, forward: true) }) ?? []
            guard !Task.isCancelled else { return }
            live.schedule(order.map(Int.init).filter { pages[$0].url != nil && !store.isUpscaled($0) }.map { index in
                LiveUpscaler.Request(
                    page: pages[index],
                    key: UpscaleKey(sourceId: source, mangaKey: key, chapterKey: chapter.key, page: UInt32(index), model: model, scale: choice.scale),
                    skipTallerThan: skip,
                    again: reloaded.contains(index)
                )
            })
        }
    }

    private func show(upscaled file: URL, for key: UpscaleKey) {
        guard key.chapterKey == chapter?.key, let with = upscaledWith, with.model == key.model, with.scale == key.scale else { return }
        reloaded.remove(Int(key.page))
        Task { await store.setUpscaled(Int(key.page), file: file) }
    }

    private func upscaledScales() async -> [String: Int] {
        let list = (try? await call { try $0.upscaledChapters(sourceId: $1, mangaKey: $2) }) ?? []
        return Dictionary(list.map { ($0.chapterKey, Int($0.scale)) }) { $1 }
    }

    // MARK: Progress

    /// The page on screen. Written right away when the last write was a while ago or this is the last page
    /// (which marks the chapter read); otherwise with the next report or `flush`.
    func report(_ page: Int) {
        guard pages.indices.contains(page) else { return }
        if self.page != page { self.page = page }
        store.prefetch(page + 1..<page + 1 + max(settings.preloadPages, 0))
        scheduleUpscaling()
        if page == recordedPage {
            pendingPage = -1
        } else if page != pages.count - 1, now().timeIntervalSince(lastRecorded) < Self.progressInterval {
            pendingPage = page
        } else {
            record(page)
        }
    }

    /// Writes a page that was held back: leaving the reader, changing chapter, the app going away.
    func flush() { if pendingPage >= 0 { record(pendingPage) } }

    private func record(_ page: Int) {
        guard let chapter else { return }
        pendingPage = -1
        recordedPage = page
        lastRecorded = now()
        let count = UInt32(pages.count)
        // Best effort: when it fails, reading goes on.
        inOrder { try $0.recordProgress(sourceId: $1, mangaKey: $2, chapter: chapter, page: UInt32(page), pageCount: count) }
    }

    /// Runs after everything recorded before it, also when the reader is gone by then.
    private func inOrder(_ body: @escaping @Sendable (Core, String, String) throws -> Void) {
        let (client, source, key, before) = (client, request.sourceID, request.mangaKey, recording)
        recording = Task.detached {
            await before?.value
            try? await client.run { try body($0, source, key) }
        }
    }

    /// Everything recorded so far is written.
    func finishRecording() async { await recording?.value }

    // MARK: Chapter list (R4)

    func chapterRows() async -> [ReaderChapterRow] {
        let progress = (try? await call { try $0.chapterProgress(sourceId: $1, mangaKey: $2) }) ?? []
        let byKey = Dictionary(progress.map { ($0.chapterKey, $0) }) { $1 }
        let downloaded = Set((try? await call { try $0.downloadedChapters(sourceId: $1, mangaKey: $2) }) ?? [])
        let upscaled = await upscaledScales()
        return chapters.map {
            ReaderChapterRow(chapter: $0, progress: byKey[$0.key], downloaded: downloaded.contains($0.key), upscaled: upscaled[$0.key] ?? 0)
        }
    }

    // MARK: Leaving

    /// "Return to title" on the last chapter's end page.
    func returnToTitle() {
        leadsToTitle = true
        close()
    }

    /// Leaves the reader. At the end of the title's last chapter it first asks to mark the title completed:
    /// when the setting is on, the title is in the library and not in Completed yet, and the source doesn't
    /// call it ongoing (an ongoing series' newest chapter isn't its end).
    func close() {
        flush()
        let atEnd = !pages.isEmpty && next == nil && page >= pages.count - 1
        let running = status == .ongoing || status == .hiatus
        guard !completionAsked, atEnd, !running, settings.askMarkCompleted else {
            isClosed = true
            return
        }
        completionAsked = true
        Task {
            askCompleted = await completableTitle()
            if askCompleted == nil { isClosed = true }
        }
    }

    private func completableTitle() async -> Int64? {
        let (source, key) = (request.sourceID, request.mangaKey)
        guard let entry = try? await client.library(folderID: nil).first(where: { $0.sourceID == source && $0.key == key }),
              let folders = try? await client.folders() else { return nil }
        guard let completed = folders.first(where: { $0.statusKey == "completed" }) else { return entry.id }
        guard let now = try? await client.titleFolders(titleID: entry.id) else { return nil }
        return now.contains(completed.id) ? nil : entry.id
    }

    /// The preferred tracker's name when signed in, to say that it is updated too.
    func trackerName() async -> String? {
        try? await client.run { core in
            let tracker = core.preferredTracker()
            return try core.trackerAccount(tracker: tracker) == nil ? nil : tracker.displayName
        }
    }

    func answerCompleted(_ mark: Bool) {
        if mark, let title = askCompleted {
            // After the page that finished the chapter; nothing is lost if it fails (the title page still offers it).
            inOrder { core, _, _ in try core.markTitleCompleted(titleId: title) }
        }
        askCompleted = nil
        isClosed = true
    }

    func stopAskingCompleted() {
        inOrder { core, _, _ in
            var settings = try core.settings()
            settings.readerAskMarkCompleted = false
            try core.setSettings(settings: settings)
        }
        answerCompleted(false)
    }
}
