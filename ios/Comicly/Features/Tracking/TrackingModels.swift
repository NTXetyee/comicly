import Foundation
import Observation

/// T7 Settings › Tracking: the preferred tracker (T13 switches it) and the ones edited by hand.
@MainActor
@Observable
final class TrackingModel {
    private(set) var isLoading = true
    private(set) var preferred = Tracker.aniList
    /// The trackers that can be the preferred one.
    private(set) var choices: [Tracker] = []
    private(set) var accounts: [Tracker: TrackerAccount] = [:]
    /// Accounts whose token is gone (a restored iPad): they need a new sign-in.
    private(set) var tokenLost: Set<Tracker> = []
    /// Titles on the preferred list as last pulled, and what's left to do about them.
    private(set) var listed = 0
    private(set) var unlinked = 0
    private(set) var removed = 0
    private(set) var queued = 0
    private(set) var queueError: String?
    /// "Back up my list": the file to save, once it is written.
    var backup: URL?
    private(set) var isBackingUp = false
    var errorMessage: String?
    /// Set after a switch, until the screen shows the first sync.
    var didSwitch = false

    @ObservationIgnored private let tracking: Tracking
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }

    init(tracking: Tracking) {
        self.tracking = tracking
        follower = Follower(tracking.client) { [weak self] event in if event == .trackersChanged { self?.reloader.request() } }
    }

    var account: TrackerAccount? { accounts[preferred] }
    var others: [Tracker] { Tracker.offered.filter { $0 != preferred } }
    /// The preferred tracker's sign-in has to be done again.
    var signInNeeded: Bool { account != nil && (tokenLost.contains(preferred) || tracking.sync.signInNeeded) }

    func load() async { await reloader.reload() }

    private func reload() async {
        let (service, tokens) = (tracking.service, tracking.tokens)
        do {
            let preferred = try await service.preferred()
            var accounts: [Tracker: TrackerAccount] = [:]
            for tracker in Tracker.offered { accounts[tracker] = try await service.account(tracker) }
            let signedIn = accounts[preferred] != nil
            let titles = signedIn ? try await service.titles(preferred) : []
            let queue = signedIn ? try await service.queue(preferred) : []
            choices = try await service.preferredChoices()
            (self.preferred, self.accounts) = (preferred, accounts)
            tokenLost = Set(accounts.keys.filter { tokens.load($0) == nil })
            listed = titles.count { !$0.removed }
            unlinked = titles.count { $0.titleId == nil && !$0.removed }
            removed = titles.count(where: \.removed)
            queued = queue.count
            queueError = queue.compactMap(\.error).first.map(coreText)
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func signOut(_ tracker: Tracker) async {
        do { try await tracking.signOut(tracker) } catch { errorMessage = error.localizedDescription }
        await load()
    }

    /// T13. The core refuses when changes for the old tracker can't be sent first; then nothing switches.
    func switchTo(_ tracker: Tracker) async {
        do {
            try await tracking.service.setPreferred(tracker)
            tracking.resetSync()
            await load()
            tracking.startSync(force: true)
            didSwitch = true
        } catch {
            errorMessage = String(localized: "Still on \(preferred.displayName). \(error.localizedDescription)")
        }
    }

    /// Writes the preferred list to a temporary file, for the save dialog to move.
    func backUp() async {
        guard !isBackingUp else { return }
        isBackingUp = true
        defer { isBackingUp = false }
        do {
            let text = try await tracking.service.export(preferred)
            let day = fileDay()
            let file = FileManager.default.temporaryDirectory.appendingPathComponent("\(preferred.displayName) manga list \(day).json")
            try Data(text.utf8).write(to: file)
            backup = file
        } catch {
            errorMessage = String(localized: "The backup wasn’t saved. \(error.localizedDescription)")
        }
    }
}

/// O5: how far bringing in the preferred tracker's list is. Read without the network.
@MainActor
@Observable
final class SyncProgressModel {
    private(set) var overview: TrackerOverview?
    @ObservationIgnored private let tracking: Tracking
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }

    init(tracking: Tracking) {
        self.tracking = tracking
        follower = Follower(tracking.client) { [weak self] event in
            switch event {
            case .trackersChanged, .trackerMatching: self?.reloader.request()
            default: break
            }
        }
    }

    func load() async { await reloader.reload() }

    private func reload() async {
        guard let tracker = try? await tracking.service.preferred() else { return }
        overview = try? await tracking.service.overview(tracker)
    }
}

/// L8 Sync center: what waits, what needs attention, recent changes with undo.
@MainActor
@Observable
final class SyncCenterModel {
    private(set) var isLoading = true
    private(set) var tracker = Tracker.aniList
    private(set) var account: TrackerAccount?
    private(set) var tokenLost = false
    private(set) var queue: [SyncQueueItem] = []
    private(set) var log: [SyncLogItem] = []
    private(set) var unlinked = 0
    private(set) var removed = 0
    /// The log entry being undone.
    private(set) var undoing: Int64?
    var errorMessage: String?

    @ObservationIgnored private let tracking: Tracking
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }

    init(tracking: Tracking) {
        self.tracking = tracking
        follower = Follower(tracking.client) { [weak self] event in if event == .trackersChanged { self?.reloader.request() } }
    }

    /// When the newest change went out.
    var pushedAt: Date? { log.first(where: \.wasSent).map { Date(timeIntervalSince1970: TimeInterval($0.at)) } }

    func load() async { await reloader.reload() }

    private func reload() async {
        let (service, tokens) = (tracking.service, tracking.tokens)
        do {
            tracker = try await service.preferred()
            account = try await service.account(tracker)
            tokenLost = account != nil && tokens.load(tracker) == nil
            let titles = account == nil ? [] : try await service.titles(tracker)
            queue = account == nil ? [] : try await service.queue(tracker)
            log = account == nil ? [] : try await service.log(limit: 100)
            unlinked = titles.count { $0.titleId == nil && !$0.removed }
            removed = titles.count(where: \.removed)
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    func undo(_ id: Int64) async {
        guard undoing == nil else { return }
        undoing = id
        do { try await tracking.service.undo(id) } catch { errorMessage = error.localizedDescription }
        await load()
        undoing = nil
    }
}

/// A source title a tracker entry can be linked to.
struct LinkCandidate: Identifiable, Equatable, Sendable {
    let sourceID: String
    let key: String
    let title: String
    let coverURL: String?
    let sourceName: String
    var id: String { "\(sourceID)/\(key)" }
}

/// The search for the title to read a tracker entry from.
struct LinkSearch: Identifiable, Equatable, Sendable {
    let entry: TrackedTitle
    var query: String
    var results: [LinkCandidate] = []
    var isSearching = false
    var selected: String?
    var isLinking = false
    var error: String?
    /// Sources that couldn't be searched.
    var failedSources: [String] = []

    var id: Int64 { entry.mediaId }
    var unsearched: String? { failedSources.isEmpty ? nil : String(localized: "Couldn’t search \(failedSources.formatted(.list(type: .and))).") }
    var pick: LinkCandidate? { results.first { $0.id == selected } }
}

/// Tracker titles without a source, entries removed on the tracker, and library titles without an entry.
@MainActor
@Observable
final class LinkTitlesModel {
    private(set) var isLoading = true
    private(set) var tracker = Tracker.aniList
    private(set) var signedIn = false
    private(set) var unlinked: [TrackedTitle] = []
    private(set) var linked: [TrackedTitle] = []
    private(set) var removed: [TrackedTitle] = []
    /// Library titles the tracker list doesn't have.
    private(set) var untracked: [LibraryEntry] = []
    var link: LinkSearch?
    var errorMessage: String?

    @ObservationIgnored private let tracking: Tracking
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private var searching: Task<Void, Never>?
    // The automatic search changes the list title by title: at most a few reloads a second.
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reloadSlowly() }

    init(tracking: Tracking) {
        self.tracking = tracking
        follower = Follower(tracking.client) { [weak self] event in
            if event == .trackersChanged || event == .libraryChanged { self?.reloader.request() }
        }
    }

    func load() async { await reloader.reload() }

    private func reload() async {
        let service = tracking.service
        do {
            let tracker = try await service.preferred()
            let signedIn = try await service.account(tracker) != nil
            let titles = signedIn ? try await service.titles(tracker) : []
            let library = signedIn ? try await tracking.client.library(folderID: nil) : []
            (self.tracker, self.signedIn) = (tracker, signedIn)
            unlinked = titles.filter { !$0.removed && $0.titleId == nil }
            linked = titles.filter { !$0.removed && $0.titleId != nil }
            removed = titles.filter(\.removed)
            untracked = library.filter { !$0.tracked && !$0.trackerRemoved }
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    private func reloadSlowly() async {
        await reload()
        try? await Task.sleep(for: .milliseconds(300))
    }

    func openLink(_ entry: TrackedTitle) {
        link = LinkSearch(entry: entry, query: entry.title)
        search()
    }

    func closeLink() {
        searching?.cancel()
        link = nil
    }

    /// Every installed source; each adds its matches as it answers.
    func search() {
        searching?.cancel()
        let query = link?.query.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        link?.results = []
        link?.selected = nil
        link?.error = nil
        link?.failedSources = []
        link?.isSearching = !query.isEmpty
        guard !query.isEmpty else { return }
        searching = Task {
            for await source in tracking.client.globalSearch(query) {
                if Task.isCancelled { return }
                if source.error != nil { link?.failedSources.append(source.sourceName) }
                link?.results += source.items.uniqued(by: \.key).prefix(8).map {
                    LinkCandidate(sourceID: $0.sourceId, key: $0.key, title: $0.title, coverURL: $0.coverUrl, sourceName: source.sourceName)
                }
            }
            if !Task.isCancelled { link?.isSearching = false }
        }
    }

    /// Links (or re-links) the entry. Changing the source of a linked title takes the old title out of the
    /// library here only: it is no longer linked, so the tracker keeps the entry.
    func confirmLink() async {
        guard let link, let pick = link.pick, !link.isLinking else { return }
        self.link?.isLinking = true
        self.link?.error = nil
        do {
            let old = link.entry.titleId
            let id = try await tracking.service.link(tracker, mediaID: link.entry.mediaId, sourceID: pick.sourceID, key: pick.key)
            if let old, old != id { try await tracking.client.removeFromLibrary(titleID: old) }
            closeLink()
            await load()
        } catch {
            self.link?.isLinking = false
            self.link?.error = error.localizedDescription
        }
    }

    func searchAgain() async { await act { try await $0.searchAgain(self.tracker) } }

    /// The title stays in the library, the tracker is untouched.
    func unlink(_ entry: TrackedTitle) async { await act { if let id = entry.titleId { try await $0.unlink(titleID: id) } } }

    /// Removed on the tracker: keep the title and stop tracking it.
    func keep(_ entry: TrackedTitle) async { await act { try await $0.forget(entry.tracker, mediaID: entry.mediaId) } }

    /// Removed on the tracker: take it out of the library too.
    func remove(_ entry: TrackedTitle) async {
        await act {
            if let id = entry.titleId { try await self.tracking.client.removeFromLibrary(titleID: id) } else { try await $0.forget(entry.tracker, mediaID: entry.mediaId) }
        }
    }

    private func act(_ body: (any TrackerService) async throws -> Void) async {
        do { try await body(tracking.service) } catch { errorMessage = error.localizedDescription }
        await load()
    }
}
