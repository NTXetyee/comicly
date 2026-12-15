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

    init(client: CoreClient?, startupError: String? = nil) {
        self.client = client
        self.coreVersion = client?.coreVersion ?? "—"
        if let startupError { phase = .failed(startupError) }
    }

    /// Opens the on-disk core, or an in-memory one for UI tests (`-ui-testing`).
    static func live(arguments: [String] = ProcessInfo.processInfo.arguments) -> AppModel {
        do {
            let client = arguments.contains("-ui-testing") ? try CoreClient.inMemory() : try CoreClient.openDefault()
            return AppModel(client: client)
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
