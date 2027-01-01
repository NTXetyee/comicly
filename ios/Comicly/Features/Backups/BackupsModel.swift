import Foundation
import Observation

/// T10 Settings › Backups & import: making backups, and what an import left to do. Opening one is `BackupImport`'s.
@MainActor
@Observable
final class BackupsModel {
    private(set) var isSaving = false
    /// The backup, for the system's save dialog to take.
    var written: URL?
    /// Where the backup made just now went.
    private(set) var savedTo: String?
    private(set) var saveError: String?
    private(set) var settings: BackupSettings?
    private(set) var folderName: String?
    private(set) var folderFailed = false
    /// Library titles whose source isn't installed.
    private(set) var unsourced: [UnsourcedTitle] = []
    /// Imported titles the tracker hasn't been told about.
    private(set) var toSend: [UnsourcedTitle] = []
    private(set) var tracker = ""
    private(set) var isSending = false
    /// How many Send sent; stays until the page is opened again.
    private(set) var sent: Int?
    private(set) var sendError: String?

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private let automatic: AutomaticBackups
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.follow() }

    init(client: CoreClient, automatic: AutomaticBackups) {
        self.client = client
        self.automatic = automatic
        follower = Follower(client) { [weak self] event in
            switch event {
            case .libraryChanged, .trackersChanged, .sourcesChanged: self?.reloader.request()
            default: break
            }
        }
    }

    func load() async {
        await loadSettings()
        await loadTitles()
    }

    private func follow() async {
        await loadTitles()
        // An import raises many changes in a row: the next look is a moment later.
        try? await Task.sleep(for: .milliseconds(300))
    }

    private func loadSettings() async {
        settings = (try? await client.run { try $0.backupSettings() }) ?? settings
        folderName = automatic.folder.name
        folderFailed = await automatic.folderFailed
    }

    private func loadTitles() async {
        // On an error what was shown stays; the next change asks again.
        guard let found = try? await client.run({ (try $0.titlesWithoutSource(), try $0.importedTitlesToSend(), $0.preferredTracker()) }) else { return }
        (unsourced, toSend, tracker) = (found.0, found.1, found.2.displayName)
    }

    /// Writes a backup to a temporary file; the save dialog then moves it where the user wants it.
    func save() async {
        guard !isSaving, written == nil else { return }
        isSaving = true
        (savedTo, saveError) = (nil, nil)
        defer { isSaving = false }
        let folder = FileManager.default.temporaryDirectory.appendingPathComponent("backup-\(UUID().uuidString)", isDirectory: true)
        do {
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            written = try await client.run { core in
                let file = folder.appendingPathComponent(core.backupFileName())
                try core.createBackup(path: file.path)
                return file
            }
        } catch {
            try? FileManager.default.removeItem(at: folder)
            saveError = error.localizedDescription
        }
    }

    /// The save dialog closed: saved somewhere, failed, or cancelled.
    func finishSaving(_ result: Result<URL, any Error>?) {
        if let folder = written?.deletingLastPathComponent() { try? FileManager.default.removeItem(at: folder) }
        written = nil
        switch result {
        case .success(let file): savedTo = file.deletingLastPathComponent().lastPathComponent
        case .failure: saveError = String(localized: "The backup couldn’t be saved there. Try another place.")
        case nil: break
        }
    }

    func setAutomatic(_ on: Bool) async {
        settings?.automatic = on
        _ = try? await client.run { core in
            var settings = try core.backupSettings()
            settings.automatic = on
            try core.setBackupSettings(settings: settings)
        }
        // Switched on, it shows at once that it works, or why it doesn't.
        if on { await automatic.run() }
        await loadSettings()
    }

    func choose(_ folder: URL) async {
        do { try await automatic.choose(folder) } catch { saveError = String(localized: "The backup couldn’t be saved there. Try another place.") }
        await loadSettings()
    }

    func useOwnFolder() async {
        await automatic.useOwnFolder()
        await loadSettings()
    }

    /// "Once a day when something changed. The last 7 are kept. Last one: today, 9:41."
    var automaticText: String {
        guard let settings, settings.automatic, let at = settings.lastAt else { return String(localized: "Once a day when something changed. The last 7 are kept.") }
        let date = Date(timeIntervalSince1970: TimeInterval(at)), calendar = Calendar.current
        let day = calendar.isDateInToday(date) ? String(localized: "today") : calendar.isDateInYesterday(date) ? String(localized: "yesterday") : date.formatted(date: .long, time: .omitted)
        return String(localized: "Once a day when something changed. The last 7 are kept. Last one: \(day), \(date.formatted(date: .omitted, time: .shortened)).")
    }

    func send() async {
        guard !isSending else { return }
        isSending = true
        (sent, sendError) = (nil, nil)
        do { sent = Int(try await client.run { try $0.sendImportedTitles() }) } catch { sendError = error.localizedDescription }
        await loadTitles()
        isSending = false
    }
}
