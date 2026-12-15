import Foundation
import Observation

/// App-wide state that mirrors the core: folders, appearance settings and a library revision.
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
    private(set) var appearance: AppearanceSettings = .default
    /// Bumped whenever the core reports a library change; library screens reload on change.
    private(set) var libraryRevision = 0
    /// Error from the last settings write, shown as an alert by the settings screens.
    var settingsError: String?

    let client: CoreClient?
    let coreVersion: String
    /// UI tests only: appearance written to the in-memory core before the first load.
    var initialAppearance: AppearanceSettings?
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
                return AppModel(client: try CoreClient.openDefault())
            }
            let model = AppModel(client: try CoreClient.inMemory())
            // `-ui-theme light|dark|black` presets the theme for screenshot tests.
            if let index = arguments.firstIndex(of: "-ui-theme"), index + 1 < arguments.count {
                let value = arguments[index + 1]
                model.initialAppearance = AppearanceSettings(
                    theme: value == "light" ? .light : .dark,
                    trueBlack: value == "black",
                    gridColumnsPortrait: 3
                )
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
        await load()
        guard let client else { return }
        for await change in client.events {
            await handle(change)
        }
    }

    func load() async {
        guard let client else { return }
        do {
            if let initial = initialAppearance {
                initialAppearance = nil
                try await client.setAppearance(initial)
            }
            let seed = initialFolders
            initialFolders = []
            for name in seed { try await client.createFolder(name: name) }
            folders = try await client.folders()
            appearance = try await client.appearance()
            phase = .ready
        } catch {
            phase = .failed(error.localizedDescription)
        }
    }

    func handle(_ change: CoreChange) async {
        guard let client else { return }
        switch change {
        case .folders:
            if let value = try? await client.folders() { folders = value }
        case .settings:
            if let value = try? await client.appearance() { appearance = value }
        case .library:
            libraryRevision &+= 1
            // Title counts live on folders, so they change with the library.
            if let value = try? await client.folders() { folders = value }
        }
    }

    /// Applies the change immediately (live re-theme) and writes it through the core.
    func updateAppearance(_ change: (inout AppearanceSettings) -> Void) async {
        var next = appearance
        change(&next)
        guard next != appearance, let client else { return }
        let previous = appearance
        appearance = next
        do {
            try await client.setAppearance(next)
        } catch {
            appearance = previous
            settingsError = error.localizedDescription
        }
    }

    func folder(id: Int64) -> FolderItem? { folders.first { $0.id == id } }
}
