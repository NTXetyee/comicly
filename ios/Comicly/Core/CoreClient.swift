import ComiclyCore
import Foundation

/// The app's only door to the Rust core.
///
/// Core calls are synchronous (local SQLite today, network later), so they run on this actor's
/// executor instead of the main thread. Core records are mapped to app-side value types here so
/// views and view models never depend on the generated bindings directly.
actor CoreClient {
    private let core: Core

    /// Change notifications from the core. Single consumer: `AppModel`.
    nonisolated let events: AsyncStream<CoreChange>

    private init(core: Core) {
        let (stream, continuation) = AsyncStream.makeStream(of: CoreChange.self, bufferingPolicy: .unbounded)
        self.core = core
        self.events = stream
        core.subscribe(listener: EventBridge(continuation: continuation))
    }

    /// Opens `<Application Support>/Comicly/comicly.db`, creating the directory if needed.
    static func openDefault() throws -> CoreClient {
        let dir = try FileManager.default
            .url(for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
            .appendingPathComponent("Comicly", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return try open(dataDirectory: dir)
    }

    static func open(dataDirectory: URL) throws -> CoreClient {
        do {
            return CoreClient(core: try Core(config: CoreConfig(dataDir: dataDirectory.path)))
        } catch let error as CoreError {
            throw CoreFailure(error)
        }
    }

    /// Fresh in-memory core for previews, tests and UI tests.
    static func inMemory() throws -> CoreClient {
        do {
            return CoreClient(core: try Core.inMemory())
        } catch let error as CoreError {
            throw CoreFailure(error)
        }
    }

    nonisolated var coreVersion: String { ComiclyCore.coreVersion() }

    // MARK: Folders

    func folders() throws -> [FolderItem] {
        try mapped { try core.folders().map(FolderItem.init) }
    }

    @discardableResult
    func createFolder(name: String) throws -> FolderItem {
        try mapped { FolderItem(try core.createFolder(name: name)) }
    }

    func renameFolder(id: Int64, name: String) throws {
        try mapped { try core.renameFolder(id: id, name: name) }
    }

    func deleteFolder(id: Int64) throws {
        try mapped { try core.deleteFolder(id: id) }
    }

    // MARK: Library

    func library(folderID: Int64?) throws -> [LibraryEntry] {
        try mapped { try core.library(folderId: folderID).map(LibraryEntry.init) }
    }

    func libraryCount() throws -> Int {
        try mapped { Int(try core.libraryCount()) }
    }

    // MARK: Folder order

    /// New order for custom folders; every custom folder id exactly once.
    func reorderFolders(ids: [Int64]) throws {
        try mapped { try core.reorderFolders(ids: ids) }
    }

    // MARK: Settings

    func preferences() throws -> Preferences {
        try mapped { Preferences(try core.settings()) }
    }

    /// Starts from the core's current settings so fields the app doesn't model survive.
    func setPreferences(_ value: Preferences) throws {
        try mapped {
            var settings = try core.settings()
            value.apply(to: &settings)
            try core.setSettings(settings: settings)
        }
    }

    private func mapped<T>(_ body: () throws -> T) throws -> T {
        do {
            return try body()
        } catch let error as CoreError {
            throw CoreFailure(error)
        }
    }
}

/// Forwards core callbacks (which may arrive on any thread) into an AsyncStream.
private final class EventBridge: EventListener {
    private let continuation: AsyncStream<CoreChange>.Continuation

    init(continuation: AsyncStream<CoreChange>.Continuation) {
        self.continuation = continuation
    }

    func onEvent(event: CoreEvent) {
        continuation.yield(CoreChange(event))
    }
}
