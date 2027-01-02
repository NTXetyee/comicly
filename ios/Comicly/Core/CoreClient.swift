@_exported import ComiclyCore
import Foundation

/// The app's only door to the Rust core.
///
/// Every core call is synchronous and some block on the network, so each one runs on a
/// concurrent background queue and is awaited from the caller. A slow source never holds up
/// other calls (covers, library reads). M0 types (folders, settings) are mapped to app types;
/// M1 records (sources, titles, history) are used as generated, they're already Sendable values.
final class CoreClient: Sendable {
    private let core: Core
    private let hub = EventHub()

    /// Shows the browser check (B6) one at a time; the app sets what shows it (`challenges.prompt`).
    let challenges: ChallengeGate

    private static let queue = DispatchQueue(label: "app.comicly.core", qos: .userInitiated, attributes: .concurrent)

    private init(core: Core) {
        self.core = core
        challenges = ChallengeGate { url, session in
            try core.setWebSession(url: url, cookies: session.cookies, userAgent: session.userAgent)
        }
        core.subscribe(listener: hub)
    }

    /// Change notifications from the core, from now on. Every call gives a stream of its own.
    func events() -> AsyncStream<CoreEvent> { hub.stream() }

    /// Called on the core's own thread, before the call that caused the event returns. For services that
    /// must not miss one (a refreshed tracker token); screens follow `events()`.
    func addListener(_ listener: @escaping @Sendable (CoreEvent) -> Void) { hub.add(listener) }

    static var defaultDirectory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("Comicly", isDirectory: true)
    }

    /// Opens `<Application Support>/Comicly/comicly.db`, creating the directory if needed.
    /// `demoSources` adds the built-in demo list and source (developer toggle in Advanced).
    /// `onNew` runs first when there is no library here yet.
    static func openDefault(demoSources: Bool = false, onNew: () -> Void = {}) throws -> CoreClient {
        let dir = defaultDirectory
        if isNew(dir) { onNew() }
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        keepOutOfBackups(dir)
        return try open(dataDirectory: dir, demoSources: demoSources)
    }

    static func isNew(_ dir: URL) -> Bool { !FileManager.default.fileExists(atPath: dir.appendingPathComponent("comicly.db").path) }

    /// What can be loaded or made again doesn't go into the device's iCloud backup: it can be many gigabytes. A chapter
    /// whose files are missing after a restore is read from its source.
    private static func keepOutOfBackups(_ dir: URL) {
        #if canImport(ObjectiveC)
        for name in ["downloads", "upscale-cache", "device-sync", "drive-sync"] {
            var folder = dir.appendingPathComponent(name, isDirectory: true)
            try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            try? folder.setResourceValues(values)
        }
        #endif
    }

    static func open(dataDirectory: URL, demoSources: Bool = false) throws -> CoreClient {
        try mapped { CoreClient(core: try Core(config: CoreConfig(dataDir: dataDirectory.path, demoSources: demoSources))) }
    }

    /// Fresh in-memory core (always has the demo source) for previews, tests and UI tests.
    static func inMemory() throws -> CoreClient {
        try mapped { CoreClient(core: try Core.inMemory()) }
    }

    var coreVersion: String { ComiclyCore.coreVersion() }

    /// Runs any core call on the background queue: `try await client.run { try $0.markRead(…) }`.
    /// Throws `CoreFailure`.
    func run<T: Sendable>(_ body: @escaping @Sendable (Core) throws -> T) async throws -> T {
        let core = self.core
        return try await withCheckedThrowingContinuation { continuation in
            Self.queue.async {
                continuation.resume(with: Result { try Self.mapped { try body(core) } })
            }
        }
    }

    /// A core call on the caller's own thread, which it holds up: only off the main thread. Throws `CoreFailure`.
    func now<T>(_ body: (Core) throws -> T) throws -> T { try Self.mapped { try body(core) } }

    /// Like `run`, for calls that load from a source: when the site asks for a browser check, it is shown
    /// and the call runs once more. Closing the browser fails the call with the original error.
    func runSource<T: Sendable>(_ body: @escaping @Sendable (Core) throws -> T) async throws -> T {
        do {
            return try await run(body)
        } catch let failure as CoreFailure where failure.kind == .challenge {
            guard await challenges.pass(failure.detail) != nil else { throw failure }
            do {
                return try await run(body)
            } catch let again as CoreFailure where again.kind == .challenge {
                throw CoreFailure(kind: .refused, detail: again.detail)
            }
        }
    }

    private static func mapped<T>(_ body: () throws -> T) throws -> T {
        do {
            return try body()
        } catch let error as CoreError {
            throw CoreFailure(error)
        }
    }

    // MARK: Folders

    func folders() async throws -> [FolderItem] {
        try await run { try $0.folders().map(FolderItem.init) }
    }

    @discardableResult
    func createFolder(name: String) async throws -> FolderItem {
        try await run { FolderItem(try $0.createFolder(name: name)) }
    }

    func renameFolder(id: Int64, name: String) async throws {
        try await run { try $0.renameFolder(id: id, name: name) }
    }

    func deleteFolder(id: Int64) async throws {
        try await run { try $0.deleteFolder(id: id) }
    }

    /// New order for custom folders; every custom folder id exactly once.
    func reorderFolders(ids: [Int64]) async throws {
        try await run { try $0.reorderFolders(ids: ids) }
    }

    // MARK: Library

    func library(folderID: Int64?) async throws -> [LibraryEntry] {
        try await run { try $0.library(folderId: folderID).map(LibraryEntry.init) }
    }

    func libraryCount() async throws -> Int {
        try await run { Int(try $0.libraryCount()) }
    }

    /// Adds a title the user has opened; returns its library id.
    @discardableResult
    func addToLibrary(sourceID: String, key: String, folderIDs: [Int64]) async throws -> Int64 {
        try await run { try $0.addToLibrary(sourceId: sourceID, key: key, folderIds: folderIDs) }
    }

    func removeFromLibrary(titleID: Int64) async throws {
        try await run { try $0.removeFromLibrary(titleId: titleID) }
    }

    func titleFolders(titleID: Int64) async throws -> [Int64] {
        try await run { try $0.titleFolders(titleId: titleID) }
    }

    func setTitleFolders(titleID: Int64, folderIDs: [Int64]) async throws {
        try await run { try $0.setTitleFolders(titleId: titleID, folderIds: folderIDs) }
    }

    // MARK: Settings

    func preferences() async throws -> Preferences {
        try await run { Preferences(try $0.settings()) }
    }

    /// Starts from the core's current settings so fields the app doesn't model survive.
    func setPreferences(_ value: Preferences) async throws {
        try await run { core in
            var settings = try core.settings()
            value.apply(to: &settings)
            try core.setSettings(settings: settings)
        }
    }

    // MARK: Onboarding

    func pendingOnboardingSteps() async throws -> [OnboardingStep] {
        try await run { try $0.onboardingState().pendingSteps }
    }

    func completeOnboardingStep(_ step: OnboardingStep) async throws {
        try await run { try $0.completeOnboardingStep(step: step) }
    }

    // MARK: Source lists

    func sourceLists() async throws -> [SourceList] {
        try await run { try $0.sourceLists() }
    }

    @discardableResult
    func addSourceList(url: String) async throws -> SourceList {
        try await run { try $0.addSourceList(url: url) }
    }

    func removeSourceList(url: String) async throws {
        try await run { try $0.removeSourceList(url: url) }
    }

    @discardableResult
    func refreshSourceLists() async throws -> [SourceList] {
        try await run { try $0.refreshSourceLists() }
    }

    // MARK: Sources

    func availableSources() async throws -> [SourceInfo] {
        try await run { try $0.availableSources() }
    }

    func installedSources() async throws -> [SourceInfo] {
        try await run { try $0.installedSources() }
    }

    @discardableResult
    func installSource(id: String) async throws -> SourceInfo {
        try await run { try $0.installSource(id: id) }
    }

    @discardableResult
    func installSourcePackage(_ data: Data) async throws -> SourceInfo {
        try await run { try $0.installSourcePackage(data: data) }
    }

    @discardableResult
    func updateSource(id: String) async throws -> SourceInfo {
        try await run { try $0.updateSource(id: id) }
    }

    func uninstallSource(id: String) async throws {
        try await run { try $0.uninstallSource(id: id) }
    }

    func setPreferredSource(id: String?) async throws {
        try await run { try $0.setPreferredSource(id: id) }
    }

    func reorderSources(ids: [String]) async throws {
        try await run { try $0.reorderSources(ids: ids) }
    }

    func listings(sourceID: String) async throws -> [Listing] {
        try await runSource { try $0.sourceListings(sourceId: sourceID) }
    }

    func filters(sourceID: String) async throws -> [Filter] {
        try await runSource { try $0.sourceFilters(sourceId: sourceID) }
    }

    /// A listing page (`listingID` set) or a search page (query + filters). `page` is 1-based.
    func browse(sourceID: String, listingID: String?, query: String?, filters: [FilterValue], page: Int) async throws -> MangaPage {
        try await runSource {
            try $0.browse(sourceId: sourceID, listingId: listingID, query: query, filters: filters, page: UInt32(page))
        }
    }

    /// Searches every installed source; yields each source's results as it finishes.
    /// The core call blocks until all sources answer, so it runs on the background queue.
    func globalSearch(_ query: String) -> AsyncStream<SourceResults> {
        let core = self.core
        return AsyncStream { continuation in
            let listener = SearchBridge(continuation: continuation)
            Self.queue.async {
                _ = try? core.globalSearchStreaming(query: query, listener: listener)
                continuation.finish()
            }
        }
    }

    // MARK: Titles

    func title(sourceID: String, key: String) async throws -> MangaWithChapters {
        try await runSource { try $0.mangaWithChapters(sourceId: sourceID, key: key) }
    }

    /// URL plus the source's headers for a cover or page image.
    func imageRequest(sourceID: String, url: String) async throws -> ImageRequest {
        try await run { try $0.imageRequest(sourceId: sourceID, url: url) }
    }

    // MARK: History

    /// Records that a title was opened (after its details loaded). Incognito records nothing.
    func recordOpened(sourceID: String, key: String) async throws {
        try await run { try $0.recordOpened(sourceId: sourceID, key: key) }
    }

    func history(limit: Int = 200, offset: Int = 0) async throws -> [HistoryEntry] {
        try await run { try $0.history(limit: UInt32(limit), offset: UInt32(offset)) }
    }

    func removeHistory(id: Int64) async throws {
        try await run { try $0.removeHistory(entryId: id) }
    }

    func clearHistory() async throws {
        try await run { try $0.clearHistory() }
    }
}

/// Hands core events to every follower. Events arrive on any thread.
private final class EventHub: EventListener, @unchecked Sendable {
    private let lock = NSLock()
    private var streams: [UUID: AsyncStream<CoreEvent>.Continuation] = [:]
    private var listeners: [@Sendable (CoreEvent) -> Void] = []

    func stream() -> AsyncStream<CoreEvent> {
        let id = UUID()
        let (stream, continuation) = AsyncStream.makeStream(of: CoreEvent.self, bufferingPolicy: .unbounded)
        continuation.onTermination = { [weak self] _ in
            guard let self else { return }
            lock.withLock { _ = streams.removeValue(forKey: id) }
        }
        lock.withLock { streams[id] = continuation }
        return stream
    }

    func add(_ listener: @escaping @Sendable (CoreEvent) -> Void) {
        lock.withLock { listeners.append(listener) }
    }

    func onEvent(event: CoreEvent) {
        let (streams, listeners) = lock.withLock { (Array(self.streams.values), self.listeners) }
        for listener in listeners { listener(event) }
        for stream in streams { stream.yield(event) }
    }
}

/// Forwards per-source search results from core worker threads.
private final class SearchBridge: SearchListener {
    private let continuation: AsyncStream<SourceResults>.Continuation

    init(continuation: AsyncStream<SourceResults>.Continuation) {
        self.continuation = continuation
    }

    func onSourceResults(results: SourceResults) {
        continuation.yield(results)
    }
}
