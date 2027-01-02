import Foundation
import Observation

/// One selected title on its way through.
struct MoveRow: Identifiable, Equatable, Sendable {
    enum Search: Sendable { case waiting, running, done }

    let title: LibraryEntry
    let sourceName: String
    var search = Search.waiting
    var candidates: [MoveCandidate] = []
    /// Where it will move; nil = it stays.
    var choice: MoveCandidate?
    /// The user chose "Don't move".
    var skipped = false
    /// It is on a picked source already.
    var alreadyThere = false
    var failedSources: [String] = []
    var moved: MoveCandidate?
    var error: String?

    var id: Int64 { title.id }

    /// Nothing was found, but not every source could be asked: "not found" would be wrong.
    var unsearched: String? {
        candidates.isEmpty && !failedSources.isEmpty ? String(localized: "Couldn’t search \(failedSources.formatted(.list(type: .and))).") : nil
    }
}

/// M10 for several titles: search the picked sources for each, let the user correct or skip, then move them
/// one at a time (core `migrate_title`), so each gets exactly the match shown.
@MainActor
@Observable
final class MoveTitlesModel {
    enum Step: Sendable { case pick, review, moving, done }

    private(set) var isLoading = true
    private(set) var step = Step.pick
    private(set) var sources: [SourceInfo] = []
    private(set) var rows: [MoveRow] = []
    private(set) var hasDownloads = false
    /// Titles handled in the current move, of `total`.
    private(set) var done = 0
    private(set) var total = 0
    private(set) var isStopping = false
    private(set) var isCorrecting = false
    var targets: Set<String> = []
    var keepRead = true
    var keepFolders = true
    var deleteDownloads = false
    var errorMessage: String?

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private let titleIDs: [Int64]
    @ObservationIgnored private var search: Task<Void, Never>?
    @ObservationIgnored private var correction: Task<Void, Never>?
    /// Sources whose browser check the user closed: not asked again for every other title.
    @ObservationIgnored private var refused: Set<String> = []

    init(client: CoreClient, titleIDs: [Int64]) {
        self.client = client
        self.titleIDs = titleIDs
    }

    /// Every title is on the only source there is.
    var noOtherSource: Bool { !rows.isEmpty && !sources.contains { source in rows.contains { $0.title.sourceID != source.id } } }
    var isSearching: Bool { step == .review && rows.contains { $0.search != .done } }
    var searched: Int { rows.count { $0.search == .done } }
    var toMove: Int { rows.count { $0.choice != nil } }
    var movedCount: Int { rows.count { $0.moved != nil } }

    func load() async {
        do {
            sources = try await client.installedSources()
            let names = Dictionary(sources.map { ($0.id, $0.name) }) { $1 }
            let library = Dictionary(try await client.library(folderID: nil).map { ($0.id, $0) }) { $1 }
            rows = titleIDs.compactMap { library[$0] }.map { MoveRow(title: $0, sourceName: names[$0.sourceID] ?? $0.sourceID) }
            hasDownloads = rows.contains { $0.title.downloadedCount > 0 }
            // The first source that not every title is on already.
            let target = sources.first { source in rows.contains { $0.title.sourceID != source.id } } ?? sources.first
            targets = Set([target?.id].compactMap { $0 })
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func searchAll() {
        guard step == .pick, !targets.isEmpty, !rows.isEmpty, !noOtherSource else { return }
        refused = []
        step = .review
        search = Task {
            for row in rows {
                if Task.isCancelled { return }
                update(row.id) { $0.search = .running }
                let already = targets.contains(row.title.sourceID)
                let (found, failed) = await find(row, nil)
                if Task.isCancelled { return }
                update(row.id) {
                    $0.search = .done
                    ($0.candidates, $0.failedSources, $0.alreadyThere) = (found, failed, already)
                    $0.choice = already ? nil : found.clearMatch
                }
            }
        }
    }

    /// The picked sources' matches, best first, and the names of those that couldn't be asked.
    private func find(_ row: MoveRow, _ query: String?) async -> ([MoveCandidate], [String]) {
        var found: [MoveCandidate] = [], failed: [String] = []
        for source in sources where targets.contains(source.id) && source.id != row.title.sourceID {
            if Task.isCancelled { break }
            if refused.contains(source.id) {
                failed.append(source.name)
                continue
            }
            do {
                let id = row.id
                let matches = try await client.runSource { try $0.migrationSearch(titleId: id, sourceId: source.id, query: query) }
                found = found.merged(matches.prefix(MoveCandidate.perSource).map { MoveCandidate($0, source: source) })
            } catch {
                if (error as? CoreFailure)?.kind == .challenge { refused.insert(source.id) }
                failed.append(source.name)
            }
        }
        return (found, failed)
    }

    private func update(_ id: Int64, _ change: (inout MoveRow) -> Void) {
        if let index = rows.firstIndex(where: { $0.id == id }) { change(&rows[index]) }
    }

    // MARK: Correcting one title

    func correct(_ id: Int64, query: String) {
        guard let row = rows.first(where: { $0.id == id }) else { return }
        correction?.cancel()
        isCorrecting = true
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        correction = Task {
            refused = []
            let (found, failed) = await find(row, text.isEmpty ? nil : text)
            if Task.isCancelled { return }
            update(id) { row in
                // A pick made before stays offered, whatever the new name finds.
                let kept = row.choice.flatMap { pick in found.contains { $0.id == pick.id } ? nil : pick }
                row.candidates = [kept].compactMap { $0 } + found
                row.failedSources = failed
            }
            isCorrecting = false
        }
    }

    /// nil = don't move this one.
    func choose(_ candidate: MoveCandidate?, for id: Int64) {
        update(id) { ($0.choice, $0.skipped) = (candidate, candidate == nil) }
        endCorrection()
    }

    func endCorrection() {
        correction?.cancel()
        isCorrecting = false
    }

    // MARK: Moving

    /// Back from the list: the search stops and the sources can be picked again.
    func backToPick() {
        guard step == .review else { return }
        search?.cancel()
        endCorrection()
        step = .pick
        rows = rows.map { MoveRow(title: $0.title, sourceName: $0.sourceName) }
    }

    func move() async {
        guard step == .review, !isSearching, toMove > 0 else { return }
        let options = MigrateOptions(keepRead: keepRead, keepFolders: keepFolders, deleteOldDownloads: hasDownloads && deleteDownloads)
        (step, done, total, isStopping) = (.moving, 0, toMove, false)
        for row in rows {
            guard let pick = row.choice else { continue }
            if isStopping { break }
            do {
                _ = try await client.runSource { try $0.migrateTitle(titleId: row.id, sourceId: pick.match.sourceId, key: pick.match.key, options: options) }
                update(row.id) { $0.moved = pick }
            } catch {
                update(row.id) { $0.error = error.localizedDescription }
            }
            done += 1
        }
        step = .done
    }

    /// The title being moved finishes; the ones after it stay.
    func stop() {
        if step == .moving { isStopping = true } else { search?.cancel() }
    }
}
