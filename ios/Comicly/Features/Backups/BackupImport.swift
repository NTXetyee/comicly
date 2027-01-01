import Foundation
import Observation

/// Opening a backup (T10): see what's in a file, import it, read what happened. The Backups page and the welcome screen
/// show the same one, and it goes on when they are left. The core does all of it.
@MainActor
@Observable
final class BackupImport {
    enum Stage: Equatable, Sendable {
        /// Nothing chosen yet.
        case none
        case reading
        /// What's in the file, before anything changes.
        case preview(BackupSummary)
        case importing
        case done(ImportResult)
    }

    /// How far the search for sources is.
    struct Progress: Equatable, Sendable {
        let done: Int
        let total: Int
        let found: Int
        var text: String { String(localized: "Looking for titles in your sources: \(done.formatted()) of \(total.formatted()), \(found.formatted()) found") }
    }

    private(set) var stage = Stage.none
    private(set) var installedSources = 0
    var useSettings = false
    /// nil while the file itself is going in: only the search for sources can be stopped.
    private(set) var progress: Progress?
    private(set) var isStopping = false
    private(set) var errorMessage: String?
    /// "Find sources" runs, for titles that are in the library already.
    private(set) var isFinding = false
    /// How many "Find sources" found; nil before it ran.
    private(set) var found: Int?
    private(set) var findError: String?

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private var follower: Follower?
    /// The picked file is only ours for a moment, so it is copied here until the import is over.
    @ObservationIgnored private var file: URL?

    init(client: CoreClient) {
        self.client = client
        follower = Follower(client) { [weak self] event in
            guard let self, isFinding || stage == .importing, case .importing(let done, let total, let found) = event, total > 0 else { return }
            progress = Progress(done: Int(done), total: Int(total), found: Int(found))
        }
    }

    var isWorking: Bool { stage == .reading || stage == .importing }
    /// One at a time: an import searches the sources too.
    var isBusy: Bool { isWorking || isFinding }
    var canStop: Bool { stage == .importing && progress != nil && !isStopping }

    /// Reads the picked file and shows what is in it. Changes nothing.
    func open(_ picked: URL) async {
        guard !isBusy else { return }
        forget()
        stage = .reading
        errorMessage = nil
        guard let copy = await Task.detached(operation: { Self.copy(of: picked) }).value else {
            return fail(String(localized: "The file couldn’t be opened."))
        }
        file = copy
        do {
            let summary = try await client.run { try $0.readBackup(path: copy.path) }
            let library = try await client.libraryCount()
            installedSources = summary.titlesToMatch > 0 ? try await client.installedSources().count : 0
            // A new device wants everything back; a library in use keeps its settings unless asked.
            useSettings = summary.hasSettings && library == 0
            stage = .preview(summary)
        } catch {
            fail(error.localizedDescription)
        }
    }

    /// The file picker itself failed.
    func fail(_ message: String) {
        forget()
        stage = .none
        errorMessage = message
    }

    private nonisolated static func copy(of picked: URL) -> URL? {
        let isScoped = picked.startAccessingSecurityScopedResource()
        defer { if isScoped { picked.stopAccessingSecurityScopedResource() } }
        let copy = FileManager.default.temporaryDirectory.appendingPathComponent("import-\(UUID().uuidString)")
        // Waits for a file that is still in the cloud.
        return Result { try coordinatedRead(picked) { try FileManager.default.copyItem(at: $0, to: copy) } }.isSuccess ? copy : nil
    }

    func start() async {
        guard case .preview(let summary) = stage, !isBusy, let file else { return }
        stage = .importing
        progress = nil
        isStopping = false
        errorMessage = nil
        let settings = summary.hasSettings && useSettings
        do {
            let result = try await client.run { try $0.importBackup(path: file.path, useSettings: settings) }
            forget()
            found = nil
            stage = .done(result)
        } catch {
            // Nothing went in: the preview is still true and Import can be pressed again.
            stage = .preview(summary)
            errorMessage = error.localizedDescription
        }
        progress = nil
    }

    /// Stops the search for sources; everything added so far stays.
    func stop() {
        guard canStop else { return }
        isStopping = true
        Task { try? await client.run { $0.cancelImport() } }
    }

    /// Back to nothing chosen: Cancel in the preview, Close on the result.
    func clear() {
        guard !isWorking else { return }
        forget()
        stage = .none
        errorMessage = nil
    }

    /// Searches the installed sources again for every title without one.
    func findSources() async {
        guard !isBusy else { return }
        isFinding = true
        (progress, found, findError) = (nil, nil, nil)
        do { found = Int(try await client.run { try $0.findMissingSources() }) } catch { findError = error.localizedDescription }
        isFinding = false
        progress = nil
    }

    /// The Backups page opens anew: what "Find sources" said last time is old news.
    func forgetFound() { if !isFinding { (found, findError) = (nil, nil) } }

    private func forget() {
        if let file { try? FileManager.default.removeItem(at: file) }
        file = nil
    }
}

extension Result {
    var isSuccess: Bool { if case .success = self { true } else { false } }
}

/// Titles imported from an app whose sources can't be installed here (the core's ids for them).
func isFromAnotherApp(_ sourceID: String) -> Bool { sourceID.hasPrefix("mihon:") || sourceID.hasPrefix("paperback:") }
