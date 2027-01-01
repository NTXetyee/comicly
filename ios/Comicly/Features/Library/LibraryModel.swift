import Foundation
import Observation

/// Which selection actions have something to do (never a button that does nothing).
struct SelectionActions: Equatable, Sendable {
    var markRead = false
    var markUnread = false
    var download = false
    var downloadUpscaled = false
}

/// A folder in the selection's folder sheet: ticked for all, none or only some selected titles.
struct FolderChoice: Identifiable, Equatable, Sendable {
    enum Membership: Sendable { case all, none, some }

    let folder: FolderItem
    let initial: Membership
    var chosen: Membership
    var id: Int64 { folder.id }

    /// Ticks or unticks a folder; one that only some titles are in can be left as it is. A title is in one
    /// tracker folder at most.
    static func toggling(_ id: Int64, in choices: [FolderChoice]) -> [FolderChoice] {
        guard let target = choices.first(where: { $0.id == id }) else { return choices }
        let next: Membership = switch target.chosen {
        case .some: .all
        case .all: .none
        case .none: target.initial == .some ? .some : .all
        }
        return choices.map {
            var choice = $0
            if choice.id == id {
                choice.chosen = next
            } else if next == .all, target.folder.isTrackerFolder, choice.folder.isTrackerFolder {
                choice.chosen = .none
            }
            return choice
        }
    }
}

/// The titles of one folder (nil = All): sorted, filtered, and the actions on several at once (L1–L5).
@MainActor
@Observable
final class LibraryModel {
    private(set) var selectedFolderID: Int64?
    /// Titles shown, sorted and filtered.
    private(set) var items: [LibraryEntry] = []
    private(set) var isLoading = true
    /// The folder itself has no titles.
    private(set) var folderIsEmpty = true
    private(set) var options: LibraryViewOptions
    /// The preferred tracker is signed in, so "Not on your tracker" says something.
    private(set) var signedIn = false
    private(set) var sourceNames: [String: String] = [:]
    /// Most recently read title of this folder, for the Resume button.
    private(set) var resume: HistoryEntry?
    var isSelecting = false
    private(set) var selected: Set<Int64> = []
    private(set) var actions = SelectionActions()
    /// A bulk action is running.
    private(set) var isWorking = false
    /// What a bulk action couldn't do, and why.
    var message: String?
    /// What the last bulk action did. It stays in the line above the titles until the next one or another folder.
    private(set) var note: String?

    @ObservationIgnored private let client: CoreClient?
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }
    @ObservationIgnored private lazy var checks = Reloader { [weak self] in await self?.checkActions() }

    init(client: CoreClient?, folderID: Int64? = nil, defaults: UserDefaults = .standard) {
        self.client = client
        self.defaults = defaults
        selectedFolderID = folderID
        options = .stored(in: defaults)
        follower = Follower(client) { [weak self] event in
            switch event {
            case .foldersChanged, .libraryChanged, .historyChanged, .downloadsChanged, .sourcesChanged, .trackersChanged, .chapterDownloaded:
                self?.reloader.request()
            default:
                break
            }
        }
    }

    /// The folder has titles, but none pass the filters.
    var nothingMatches: Bool { !folderIsEmpty && items.isEmpty }
    var selectedItems: [LibraryEntry] { items.filter { selected.contains($0.id) } }

    func load() async { await reloader.reload() }

    /// Picks a folder from the pill row and reloads.
    func select(folderID: Int64?) async {
        endSelection()
        note = nil
        selectedFolderID = folderID
        await load()
    }

    /// The folder a swipe leads to: the pills' order, `step` further. nil where the row ends.
    nonisolated static func neighbor(of id: Int64?, step: Int, folders: [FolderItem], showsAll: Bool) -> Int64?? {
        let row: [Int64?] = (showsAll ? [nil] : []) + folders.map(\.id)
        guard let index = row.firstIndex(of: id), row.indices.contains(index + step) else { return nil }
        return .some(row[index + step])
    }

    /// The selected folder still exists; otherwise fall back to All.
    func validateSelection(against folders: [FolderItem]) async {
        if let id = selectedFolderID, !folders.contains(where: { $0.id == id }) { await select(folderID: nil) }
    }

    func setOptions(_ change: (inout LibraryViewOptions) -> Void) {
        change(&options)
        options.store(in: defaults)
        reloader.request()
    }

    func clearFilters() { setOptions { ($0.onlyUnread, $0.onlyDownloaded) = (false, false) } }

    private func reload() async {
        guard let client else {
            isLoading = false
            return
        }
        // Another screen may have changed the sorting: it is one choice for the whole library.
        options = .stored(in: defaults)
        let folder = selectedFolderID
        do {
            let all = try await client.library(folderID: folder)
            let history = (try? await client.history(limit: 1000)) ?? []
            let names = (try? await client.installedSources()) ?? []
            let signedIn = (try? await client.run { try $0.trackerAccount(tracker: $0.preferredTracker()) != nil }) ?? false
            // Another folder was tapped meanwhile: its own reload is already asked for.
            guard folder == selectedFolderID else { return }
            let rank = Dictionary(history.enumerated().map { ($1.titleId, $0) }) { first, _ in first }
            items = options.apply(to: all, readRank: rank)
            folderIsEmpty = all.isEmpty
            sourceNames = Dictionary(names.map { ($0.id, $0.name) }) { $1 }
            self.signedIn = signedIn
            // Only where the title is: a folder without it would show a button for something not on the page.
            let last = history.first { $0.chapterKey != nil }
            resume = last.flatMap { entry in all.contains { $0.id == entry.titleId } ? entry : nil }
            selected.formIntersection(items.map(\.id))
            isLoading = false
            if !selected.isEmpty { checks.request() }
        } catch {
            isLoading = false
            message = error.localizedDescription
        }
    }

    // MARK: Selection (L5)

    func toggle(_ id: Int64) { change { $0.formSymmetricDifference([id]) } }
    func selectAll() { change { $0 = Set(items.map(\.id)) } }

    /// Starts selecting with one title.
    func startSelecting(_ id: Int64? = nil) {
        note = nil
        isSelecting = true
        change { $0 = id.map { [$0] } ?? [] }
    }

    func endSelection() {
        guard !isWorking else { return }
        isSelecting = false
        change { $0 = [] }
    }

    private func change(_ edit: (inout Set<Int64>) -> Void) {
        guard !isWorking else { return }
        edit(&selected)
        if selected.isEmpty { actions = SelectionActions() } else { checks.request() }
    }

    private func checkActions() async {
        let items = selectedItems
        guard let client, !items.isEmpty else { return }
        let found = (try? await client.run { core in
            var actions = SelectionActions()
            let queue = try core.downloads()
            for item in items {
                let read = Set(try core.chapterProgress(sourceId: item.sourceID, mangaKey: item.key).filter(\.read).map(\.chapterKey))
                actions.markRead = actions.markRead || item.unreadCount > 0
                actions.markUnread = actions.markUnread || !read.isEmpty
                if item.unreadCount > 0, item.hasSource, !actions.download || !actions.downloadUpscaled {
                    let chapters = try core.storedChapters(sourceId: item.sourceID, mangaKey: item.key).filter { !$0.locked && !read.contains($0.key) }
                    let have = try Self.saved(item, queue, core)
                    let upscaled = try Self.savedUpscaled(item, queue, core)
                    actions.download = actions.download || chapters.contains { !have.contains($0.key) }
                    actions.downloadUpscaled = actions.downloadUpscaled || chapters.contains { !upscaled.contains($0.key) }
                }
            }
            return actions
        }) ?? SelectionActions()
        if !selected.isEmpty { actions = found }
    }

    /// Chapters downloaded, or in the queue.
    private nonisolated static func saved(_ item: LibraryEntry, _ queue: [DownloadItem], _ core: Core) throws -> Set<String> {
        Set(try core.downloadedChapters(sourceId: item.sourceID, mangaKey: item.key))
            .union(queue.filter { $0.sourceId == item.sourceID && $0.mangaKey == item.key }.map(\.chapter.key))
    }

    /// Chapters saved upscaled, or on their way to it.
    private nonisolated static func savedUpscaled(_ item: LibraryEntry, _ queue: [DownloadItem], _ core: Core) throws -> Set<String> {
        Set(try core.upscaledChapters(sourceId: item.sourceID, mangaKey: item.key).map(\.chapterKey))
            .union(queue.filter { $0.sourceId == item.sourceID && $0.mangaKey == item.key && $0.upscale > 0 }.map(\.chapter.key))
    }

    // MARK: Bulk actions

    func mark(read: Bool) async {
        await bulk(
            titles: read ? { String(localized: "\(counted($0, .title)) marked read") } : { String(localized: "\(counted($0, .title)) marked unread") },
            chapters: read ? { String(localized: "\(counted($0, .chapter)) marked read") } : { String(localized: "\(counted($0, .chapter)) marked unread") }
        ) { client, item in
            try await client.run { core in
                let done = Set(try core.chapterProgress(sourceId: item.sourceID, mangaKey: item.key).filter(\.read).map(\.chapterKey))
                let keys = read
                    ? try core.storedChapters(sourceId: item.sourceID, mangaKey: item.key).map(\.key).filter { !done.contains($0) }
                    : Array(done)
                if !keys.isEmpty { try core.markRead(sourceId: item.sourceID, mangaKey: item.key, chapterKeys: keys, read: read) }
                return keys.count
            }
        }
    }

    /// L4: queues each title's unread chapters, oldest first. Upscaled: they are upscaled after downloading,
    /// and downloaded ones are only upscaled.
    func downloadUnread(upscaled: Bool = false) async {
        // A source whose browser check the user closed isn't asked again for every other title of it.
        var refused: [String: any Error] = [:]
        await bulk(
            titles: nil,
            chapters: { String(localized: "\(counted($0, .chapter)) added to Downloads") },
            none: upscaled ? String(localized: "Every unread chapter is already upscaled or queued") : String(localized: "Nothing to download")
        ) { client, item in
            guard item.hasSource else { return 0 }
            if let error = refused[item.sourceID] { throw error }
            let chapters: [Chapter]
            do {
                chapters = try await client.title(sourceID: item.sourceID, key: item.key).chapters
            } catch let error as CoreFailure where error.kind == .challenge {
                refused[item.sourceID] = error
                throw error
            }
            return try await client.run { core in
                let read = Set(try core.chapterProgress(sourceId: item.sourceID, mangaKey: item.key).filter(\.read).map(\.chapterKey))
                let queue = try core.downloads()
                let have = try upscaled ? Self.savedUpscaled(item, queue, core) : Self.saved(item, queue, core)
                let wanted = Array(chapters.reversed().filter { !read.contains($0.key) && !have.contains($0.key) && !$0.locked })
                if wanted.isEmpty { return 0 }
                if upscaled {
                    try core.enqueueUpscaledDownloads(sourceId: item.sourceID, mangaKey: item.key, chapters: wanted)
                } else {
                    try core.enqueueDownloads(sourceId: item.sourceID, mangaKey: item.key, chapters: wanted)
                }
                return wanted.count
            }
        }
    }

    func remove() async {
        await bulk(titles: { String(localized: "\(counted($0, .title)) removed") }, chapters: nil) { client, item in
            try await client.removeFromLibrary(titleID: item.id)
            return 1
        }
    }

    /// Each folder with how many of the selected titles are in it.
    func folderChoices() async -> [FolderChoice] {
        let ids = selectedItems.map(\.id)
        guard let client, !ids.isEmpty else { return [] }
        do {
            let members = try await client.run { core in try ids.map { Set(try core.titleFolders(titleId: $0)) } }
            return try await client.folders().map { folder in
                let count = members.count { $0.contains(folder.id) }
                let membership: FolderChoice.Membership = count == 0 ? .none : count == members.count ? .all : .some
                return FolderChoice(folder: folder, initial: membership, chosen: membership)
            }
        } catch {
            message = error.localizedDescription
            return []
        }
    }

    func apply(_ choices: [FolderChoice]) async {
        let add = Set(choices.filter { $0.chosen == .all }.map(\.id)), drop = Set(choices.filter { $0.chosen == .none }.map(\.id))
        await bulk(titles: { String(localized: "Folders updated for \(counted($0, .title))") }, chapters: nil) { client, item in
            try await client.run { core in
                let now = Set(try core.titleFolders(titleId: item.id))
                let next = now.union(add).subtracting(drop)
                if next == now { return 0 }
                try core.setTitleFolders(titleId: item.id, folderIds: Array(next))
                return 1
            }
        }
    }

    /// Runs `action` on every selected title. It returns how much it changed (0 = nothing to do). What worked
    /// is noted above the titles, what failed is said in a message. The note counts titles or, when only one
    /// title changed or `titles` is nil, chapters.
    private func bulk(
        titles: ((Int) -> String)?,
        chapters: ((Int) -> String)?,
        none: String? = nil,
        action: (CoreClient, LibraryEntry) async throws -> Int
    ) async {
        let items = selectedItems
        guard let client, !items.isEmpty, !isWorking else { return }
        isWorking = true
        var changedTitles = 0, changed = 0, failed = 0, reason = ""
        for item in items {
            do {
                let count = try await action(client, item)
                changed += count
                changedTitles += count > 0 ? 1 : 0
            } catch {
                failed += 1
                if reason.isEmpty { reason = error.localizedDescription }
            }
        }
        isWorking = false
        endSelection()
        var done: String?
        if changed == 0 {
            done = failed == 0 ? none : nil
        } else if let chapters, titles == nil || changedTitles == 1 {
            done = chapters(changed)
        } else {
            done = titles?(changedTitles)
        }
        note = done
        if failed > 0 { message = String(localized: "\(counted(failed, .title)) failed: \(reason)") }
        reloader.request()
    }

    /// "Reading · 3 titles" style status line under the title, with what was just done.
    static func statusLine(folder: FolderItem?, count: Int, note: String? = nil) -> String {
        [folder?.name ?? String(localized: "All"), counted(count, .title), note].compactMap { $0 }.joined(separator: " · ")
    }
}
