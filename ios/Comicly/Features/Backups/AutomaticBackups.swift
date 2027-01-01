import Foundation

/// The daily backup. The core decides when one is due, writes it and keeps the last seven; this knows where to: a folder
/// the user picked, or Comicly's own one in the Files app.
actor AutomaticBackups {
    nonisolated let folder: PickedFolder
    /// Comicly's own folder in the Files app.
    nonisolated let own: URL
    private let client: CoreClient

    init(client: CoreClient, own: URL, defaults: SharedDefaults = SharedDefaults(value: .standard)) {
        self.client = client
        self.own = own
        folder = PickedFolder(key: "backups.folder", defaults: defaults)
    }

    /// The picked folder is gone, or can't be used any more.
    private(set) var folderFailed = false

    /// Writes one if it is due. Why it couldn't is in the core's `backupSettings`, or in `folderFailed`.
    func run() async {
        let (client, folder, own) = (client, folder, own)
        // One call at a time on the folder: the core's are synchronous, so the folder stays open for them.
        folderFailed = await Task.detached {
            do {
                let isPicked = try folder.use { url in try client.now { try Self.write(to: url.path, $0) } } != nil
                if !isPicked {
                    try FileManager.default.createDirectory(at: own, withIntermediateDirectories: true)
                    try client.now { core in
                        // nil: what the core writes to is the default we give it.
                        if try core.backupSettings().folder != nil { try core.setBackupSettings(settings: core.backupSettings().with(folder: nil)) }
                        _ = try core.automaticBackup(defaultFolder: own.path)
                    }
                }
                return false
            } catch is CoreFailure {
                // The core remembers it.
                return false
            } catch {
                return folder.isPicked
            }
        }.value
    }

    /// The path of a picked folder can change; a new one gets a backup at once.
    private static func write(to path: String, _ core: Core) throws {
        let settings = try core.backupSettings()
        if settings.folder != path { try core.setBackupSettings(settings: settings.with(folder: path)) }
        _ = try core.automaticBackup(defaultFolder: path)
    }

    /// The user picked a folder. It gets a backup right away, so the choice shows that it works.
    func choose(_ url: URL) async throws {
        try folder.keep(url)
        // After a reinstall today's backup in the old folder holds the library that the user wants back: never write over it.
        _ = try? folder.use { url in
            let day = fileDay()
            let today = url.appendingPathComponent("Comicly automatic backup \(day).comicly")
            guard FileManager.default.fileExists(atPath: today.path) else { return }
            var number = 1
            var kept: URL
            repeat {
                kept = url.appendingPathComponent("Comicly automatic backup \(day) earlier \(number).comicly")
                number += 1
            } while FileManager.default.fileExists(atPath: kept.path)
            try FileManager.default.moveItem(at: today, to: kept)
        }
        await run()
    }

    func useOwnFolder() async {
        folder.forget()
        await run()
    }
}

private extension BackupSettings {
    func with(folder: String?) -> BackupSettings {
        var copy = self
        copy.folder = folder
        return copy
    }
}
