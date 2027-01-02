import Foundation
import Observation

/// App-wide state that mirrors the core: folders, settings and a library revision.
/// Refreshes itself on core events so every screen stays in sync with the database.
@MainActor
@Observable
final class AppModel {
    enum Phase: Equatable {
        case loading
        case ready
        case failed(String)
    }

    private(set) var phase: Phase = .loading
    private(set) var folders: [FolderItem] = []
    private(set) var preferences: Preferences = .default
    /// Bumped whenever the core reports a library change; library screens reload on change.
    private(set) var libraryRevision = 0
    /// Bumped on `SourcesChanged` (installed sources, lists, preferred, order).
    private(set) var sourcesRevision = 0
    /// Bumped on `HistoryChanged`.
    private(set) var historyRevision = 0
    /// Bumped on `DownloadsChanged` (the queue, and what is on the device).
    private(set) var downloadsRevision = 0
    /// Bumped on `TrackersChanged` (accounts, links, the sync queue).
    private(set) var trackersRevision = 0
    /// The language of every title, for its badge.
    private(set) var languages = LanguageLabels()
    @ObservationIgnored private var saving: Task<Void, Never>?
    @ObservationIgnored private var unsaved = 0
    /// Titles in the whole library (the "All" folder's count).
    private(set) var libraryCount = 0
    /// Error from the last settings write, shown as an alert by the settings screens.
    var settingsError: String?

    let client: CoreClient?
    let coreVersion: String
    /// UI tests only: settings written to the in-memory core before the first load.
    var initialPreferences: Preferences?
    /// Covers per row that suit an iPad, for its first start (the core's defaults are a phone's).
    var firstColumns: (portrait: Int, landscape: Int)?
    /// UI tests only: custom folders created before the first load.
    var initialFolders: [String] = []

    init(client: CoreClient?, startupError: String? = nil) {
        self.client = client
        self.coreVersion = client?.coreVersion ?? "—"
        if let startupError { phase = .failed(startupError) }
    }

    /// Opens the on-disk core, or an in-memory one for UI tests (`-ui-testing`).
    static func live(arguments: [String] = ProcessInfo.processInfo.arguments) -> AppModel {
        do {
            guard arguments.contains("-ui-testing") else {
                return AppModel(client: try CoreClient.openDefault(demoSources: DeveloperSettings.demoSources, onNew: { KeychainSecrets.forgetAll() }))
            }
            let model = AppModel(client: try CoreClient.inMemory())
            // `-ui-theme light|dark|black` presets the theme for screenshot tests.
            if let index = arguments.firstIndex(of: "-ui-theme"), index + 1 < arguments.count {
                let value = arguments[index + 1]
                model.initialPreferences = Preferences(
                    theme: value == "light" ? .light : .dark,
                    trueBlack: value == "black",
                    gridColumnsPortrait: 3
                )
            }
            // `-ui-accent 8B6CF0`
            if let index = arguments.firstIndex(of: "-ui-accent"), index + 1 < arguments.count {
                var preferences = model.initialPreferences ?? Preferences(theme: .dark, trueBlack: false, gridColumnsPortrait: 3)
                preferences.accentColor = UInt32(arguments[index + 1], radix: 16)
                model.initialPreferences = preferences
            }
            if arguments.contains("-ui-sample-folders") {
                model.initialFolders = ["Favorites", "Weekend binge"]
            }
            return model
        } catch {
            return AppModel(client: nil, startupError: error.localizedDescription)
        }
    }

    var customFolders: [FolderItem] { folders.filter { !$0.isTrackerFolder } }
    var trackerFolders: [FolderItem] { folders.filter(\.isTrackerFolder) }

    /// Loads everything once, then follows core events until the calling task is cancelled.
    func run() async {
        // Followed before the first load, so a change in between isn't missed.
        let events = client?.events()
        await load()
        guard let events else { return }
        for await event in events {
            await handle(event)
        }
    }

    func load() async {
        guard let client else { return }
        do {
            if let initial = initialPreferences {
                initialPreferences = nil
                try await client.setPreferences(initial)
            }
            if let columns = firstColumns {
                firstColumns = nil
                var settings = try await client.preferences()
                (settings.gridColumnsPortrait, settings.gridColumnsLandscape) = columns
                try await client.setPreferences(settings)
            }
            let seed = initialFolders
            initialFolders = []
            for name in seed { try await client.createFolder(name: name) }
            folders = try await client.folders()
            preferences = try await client.preferences()
            libraryCount = try await client.libraryCount()
            await loadLanguages()
            phase = .ready
        } catch {
            phase = .failed(error.localizedDescription)
        }
    }

    func handle(_ event: CoreEvent) async {
        guard let client else { return }
        switch event {
        case .foldersChanged:
            if let value = try? await client.folders() { folders = value }
        case .settingsChanged:
            // While a change is being written, what is stored is older than what is shown.
            if let value = try? await client.preferences(), unsaved == 0 { preferences = value }
        case .libraryChanged:
            libraryRevision &+= 1
            // Title counts live on folders, so they change with the library.
            if let value = try? await client.folders() { folders = value }
            if let value = try? await client.libraryCount() { libraryCount = value }
            await loadLanguages()
        case .sourcesChanged:
            sourcesRevision &+= 1
            await loadLanguages()
        case .historyChanged:
            historyRevision &+= 1
        case .downloadsChanged:
            downloadsRevision &+= 1
        case .trackersChanged:
            trackersRevision &+= 1
        case .downloadProgress, .chapterDownloaded, .trackerTokenChanged, .trackerMatching, .migrating, .importing:
            // Followed where they are shown.
            break
        }
    }

    /// When it fails, the badges stay as they were.
    private func loadLanguages() async {
        guard let value = try? await client?.run({ LanguageLabels(try $0.titleLanguages()) }), value != languages else { return }
        languages = value
    }

    /// Applies the change immediately (live re-theme) and writes it through the core.
    func updatePreferences(_ change: (inout Preferences) -> Void) async {
        var next = preferences
        change(&next)
        guard next != preferences, let client else { return }
        await save(next, client).value
    }

    /// Synchronous variant for bindings: updates the UI now, writes through the core in a task.
    func edit(_ change: (inout Preferences) -> Void) {
        var next = preferences
        change(&next)
        guard next != preferences, let client else { return }
        save(next, client)
    }

    /// One write after the other: of two quick changes the later one has to win.
    @discardableResult
    private func save(_ next: Preferences, _ client: CoreClient) -> Task<Void, Never> {
        preferences = next
        unsaved += 1
        let before = saving
        let task = Task {
            await before?.value
            do {
                try await client.setPreferences(next)
                unsaved -= 1
            } catch {
                unsaved -= 1
                settingsError = error.localizedDescription
                if unsaved == 0, let stored = try? await client.preferences() { preferences = stored }
            }
        }
        saving = task
        return task
    }

    func folder(id: Int64) -> FolderItem? { folders.first { $0.id == id } }

    /// Moves custom folders (L6 drag handles); the core owns the order.
    func moveCustomFolders(fromOffsets source: IndexSet, toOffset destination: Int) async {
        guard let client else { return }
        var ids = customFolders.map(\.id)
        ids = ids.moving(source, to: destination)
        do {
            try await client.reorderFolders(ids: ids)
            await handle(.foldersChanged)
        } catch {
            settingsError = error.localizedDescription
        }
    }
}
