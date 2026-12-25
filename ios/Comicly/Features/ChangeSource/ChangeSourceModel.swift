import Foundation
import Observation

/// A title on another source, with what the screen shows about it.
struct MoveCandidate: Identifiable, Equatable, Sendable {
    let match: MigrationCandidate
    let sourceName: String
    let language: String?
    /// nil while being counted, or when `countFailed`.
    var chapters: Int?
    var countFailed = false

    var id: TitleKey { TitleKey(sourceID: match.sourceId, key: match.key) }
    /// A score from here on is a clear name match.
    var isConfident: Bool { match.score >= 0.9 }

    /// Shown per source.
    static let perSource = 6

    init(_ match: MigrationCandidate, source: SourceInfo) {
        self.match = match
        sourceName = source.name
        language = source.languages.count == 1 ? source.languages[0] : nil
    }
}

extension [MoveCandidate] {
    /// Best name match first; equal ones keep the order they came in.
    func merged(_ more: [MoveCandidate]) -> [MoveCandidate] {
        (self + more).enumerated()
            .sorted { $0.element.match.score == $1.element.match.score ? $0.offset < $1.offset : $0.element.match.score > $1.element.match.score }
            .map(\.element)
    }

    /// The match to suggest for one of many titles: a clear name match, unless its source has another that is
    /// nearly as good (a colored edition, a side story; the core's matching asks for the same gap). Expects
    /// the best one first.
    var clearMatch: MoveCandidate? {
        first { best in
            best.isConfident && !contains { $0.id != best.id && $0.match.sourceId == best.match.sourceId && best.match.score - $0.match.score < 0.08 }
        }
    }
}

/// M10: every other installed source is searched for one library title, then it moves (core `migrate_title`).
@MainActor
@Observable
final class ChangeSourceModel {
    private(set) var currentName = ""
    /// Chapters stored for the title where it is now.
    private(set) var currentChapters: Int?
    private(set) var hasDownloads = false
    private(set) var isSearching = true
    /// There is no other installed source to move to.
    private(set) var noOtherSource = false
    private(set) var candidates: [MoveCandidate] = []
    private(set) var failedSources: [String] = []
    private(set) var isMoving = false
    /// The title at its new source, once moved.
    private(set) var moved: TitleRef?
    var query = ""
    var selected: TitleKey?
    var keepRead = true
    var keepFolders = true
    var deleteDownloads = false
    var errorMessage: String?

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private let titleID: Int64
    @ObservationIgnored private var search: Task<Void, Never>?
    @ObservationIgnored private var sourceID = ""

    init(client: CoreClient, titleID: Int64) {
        self.client = client
        self.titleID = titleID
    }

    var pick: MoveCandidate? { candidates.first { $0.id == selected } }
    var canSwitch: Bool { pick != nil && !isMoving && moved == nil }

    /// Loads and searches.
    func start() {
        guard search == nil else { return }
        search = Task { if await load() { await searchSources(nil) } }
    }

    func stop() { search?.cancel() }

    /// A blank query searches the title's own name again.
    func submit() {
        guard !isMoving, !noOtherSource, !sourceID.isEmpty else { return }
        search?.cancel()
        let text = query.trimmingCharacters(in: .whitespacesAndNewlines)
        search = Task { await searchSources(text.isEmpty ? nil : text) }
    }

    private func load() async -> Bool {
        do {
            guard let title = try await client.library(folderID: nil).first(where: { $0.id == titleID }) else {
                errorMessage = CoreFailure(kind: .titleNotFound).errorDescription
                isSearching = false
                return false
            }
            sourceID = title.sourceID
            currentName = try await client.installedSources().first { $0.id == title.sourceID }?.name ?? title.sourceID
            let chapters = try? await client.run { try $0.storedChapters(sourceId: title.sourceID, mangaKey: title.key).count }
            currentChapters = chapters == 0 ? nil : chapters
            hasDownloads = title.downloadedCount > 0
            return true
        } catch {
            errorMessage = error.localizedDescription
            isSearching = false
            return false
        }
    }

    private func searchSources(_ query: String?) async {
        isSearching = true
        (candidates, failedSources, selected, errorMessage) = ([], [], nil, nil)
        let others = ((try? await client.installedSources()) ?? []).filter { $0.id != sourceID }
        noOtherSource = others.isEmpty
        let titleID = titleID
        var counts: [Task<Void, Never>] = []
        await withTaskGroup(of: (SourceInfo, [MigrationCandidate]?).self) { group in
            for source in others {
                group.addTask { [client] in
                    (source, try? await client.runSource { try $0.migrationSearch(titleId: titleID, sourceId: source.id, query: query) })
                }
            }
            for await (source, found) in group {
                if Task.isCancelled { break }
                guard let found else {
                    failedSources.append(source.name)
                    continue
                }
                let shown = found.prefix(MoveCandidate.perSource).map { MoveCandidate($0, source: source) }
                candidates = candidates.merged(shown)
                // Beside the other sources' searches: a count never holds the results back.
                counts.append(Task { for candidate in shown { await count(candidate) } })
            }
        }
        guard !Task.isCancelled else {
            for count in counts { count.cancel() }
            return
        }
        isSearching = false
        selected = selected ?? candidates.first(where: \.isConfident)?.id
    }

    /// Not `runSource`: a browser check must not open just to count chapters.
    private func count(_ candidate: MoveCandidate) async {
        if Task.isCancelled { return }
        let (source, key) = (candidate.match.sourceId, candidate.match.key)
        let chapters = try? await client.run { try $0.chapters(sourceId: source, key: key).count }
        guard let index = candidates.firstIndex(where: { $0.id == candidate.id }) else { return }
        (candidates[index].chapters, candidates[index].countFailed) = (chapters, chapters == nil)
    }

    func switchSource() async {
        guard canSwitch, let match = pick?.match else { return }
        isMoving = true
        errorMessage = nil
        let titleID = titleID
        let options = MigrateOptions(keepRead: keepRead, keepFolders: keepFolders, deleteOldDownloads: hasDownloads && deleteDownloads)
        do {
            _ = try await client.runSource { try $0.migrateTitle(titleId: titleID, sourceId: match.sourceId, key: match.key, options: options) }
            search?.cancel()
            moved = TitleRef(sourceID: match.sourceId, key: match.key, title: match.title, coverURL: match.coverUrl)
        } catch {
            errorMessage = error.localizedDescription
        }
        isMoving = false
    }
}
