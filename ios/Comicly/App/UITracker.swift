import Foundation

/// `-ui-tracker`: a tracker for UI tests, which have no account. It keeps a small list of its own and answers like the real
/// ones: AniList is signed in, the others take any name and password. Linking adds the title to the real library.
final class UITracker: TrackerService, @unchecked Sendable {
    static let isOn = Set(ProcessInfo.processInfo.arguments).isSuperset(of: ["-ui-testing", "-ui-tracker"])

    private struct State {
        var accounts: Set<Tracker> = [.aniList]
        var preferred = Tracker.aniList
        var entries: [TrackedTitle] = []
        var queue: [SyncQueueItem] = []
        var log: [SyncLogItem] = []
        var manual: [String: ManualEntry] = [:]
    }

    private let client: CoreClient
    private let lock = NSLock()
    private var state = State()

    init(client: CoreClient) {
        self.client = client
        let now = Int64(Date().timeIntervalSince1970)
        state.entries = [
            Self.entry(1, "The Silent Blade", .reading, 12, 141),
            Self.entry(2, "The Glass Orchard", .planning, 0, 0),
            Self.entry(3, "The Ember Crown", .dropped, 7, 30, removed: true),
        ]
        state.queue = [SyncQueueItem(id: 1, tracker: .aniList, mediaId: 1, title: "The Silent Blade", kind: .progress, value: "13", attempts: 1, error: nil)]
        state.log = [
            SyncLogItem(id: 2, at: now - 9000, tracker: .aniList, mediaId: 2, titleId: nil, title: "The Glass Orchard", kind: .statusPulled, value: "PLANNING", previous: "CURRENT", canUndo: true, undone: false),
            SyncLogItem(id: 1, at: now - 200_000, tracker: .aniList, mediaId: 1, titleId: nil, title: "The Silent Blade", kind: .added, value: "CURRENT", previous: nil, canUndo: false, undone: false),
        ]
    }

    private static func entry(_ id: Int64, _ title: String, _ status: TrackerStatus, _ progress: UInt32, _ chapters: UInt32, removed: Bool = false, titleID: Int64? = nil) -> TrackedTitle {
        TrackedTitle(tracker: .aniList, mediaId: id, title: title, altTitles: [], coverUrl: nil, status: status, progress: progress, chapters: chapters, score: 0, removed: removed, titleId: titleID)
    }

    private func with<T>(_ body: (inout State) throws -> T) rethrows -> T { try lock.withLock { try body(&state) } }

    private func account(named tracker: Tracker) -> TrackerAccount { TrackerAccount(tracker: tracker, userId: 1, name: "reader", avatarUrl: nil, expiresAt: nil) }

    func preferred() async throws -> Tracker { with { $0.preferred } }
    func preferredChoices() async throws -> [Tracker] { Tracker.offered }
    func setPreferred(_ tracker: Tracker) async throws { with { $0.preferred = tracker } }
    func account(_ tracker: Tracker) async throws -> TrackerAccount? { with { $0.accounts.contains(tracker) } ? account(named: tracker) : nil }
    func signInURL(_ tracker: Tracker) async throws -> String { "https://tracker.invalid/" }
    func isRedirect(_ tracker: Tracker, url: String) async throws -> Bool { false }
    func signIn(_ tracker: Tracker, url: String) async throws -> TrackerSignIn { signedIn(tracker) }
    func signIn(_ tracker: Tracker, user: String, password: String) async throws -> TrackerSignIn { signedIn(tracker) }
    private func signedIn(_ tracker: Tracker) -> TrackerSignIn {
        with { _ = $0.accounts.insert(tracker) }
        return TrackerSignIn(account: account(named: tracker), token: "ui-testing")
    }
    func signOut(_ tracker: Tracker) async throws { with { _ = $0.accounts.remove(tracker) } }
    func use(token: String, for tracker: Tracker) async throws {}

    /// What waits is only sent when asked for, so that a test sees it waiting first.
    func sync(_ tracker: Tracker, force: Bool) async throws -> TrackerSyncResult? {
        guard force else { return nil }
        let sent = with { state in
            let sent = state.queue
            state.queue = []
            for item in sent { Self.send(&state, item.mediaId, .progressSent, item.value, previous: "12") }
            return sent.count
        }
        return TrackerSyncResult(added: 0, updated: 0, flagged: 0, unlinked: 0, sent: UInt32(sent), queued: 0, queueError: nil, backupPath: nil)
    }

    private static func send(_ state: inout State, _ media: Int64, _ kind: SyncLogKind, _ value: String, previous: String?) {
        guard let index = state.entries.firstIndex(where: { $0.mediaId == media }) else { return }
        if kind == .progressSent { state.entries[index].progress = UInt32(value) ?? 0 }
        let entry = state.entries[index]
        let id = (state.log.map(\.id).max() ?? 0) + 1
        state.log.insert(SyncLogItem(id: id, at: Int64(Date().timeIntervalSince1970), tracker: .aniList, mediaId: media, titleId: entry.titleId, title: entry.title, kind: kind, value: value, previous: previous, canUndo: true, undone: false), at: 0)
    }

    func overview(_ tracker: Tracker) async throws -> TrackerOverview {
        with { state in
            let listed = state.entries.filter { !$0.removed }
            let linked = listed.count { $0.titleId != nil }
            return TrackerOverview(tracker: tracker, total: UInt32(listed.count), linked: UInt32(linked), needALook: UInt32(listed.count - linked), waiting: 0, removed: UInt32(state.entries.count - listed.count), folders: 6, pulled: true)
        }
    }
    func titles(_ tracker: Tracker) async throws -> [TrackedTitle] { with { $0.entries } }
    func queue(_ tracker: Tracker) async throws -> [SyncQueueItem] { with { $0.queue } }
    func export(_ tracker: Tracker) async throws -> String { "{}" }

    func entry(titleID: Int64) async throws -> TrackedTitle? { with { $0.entries.first { $0.titleId == titleID } } }
    func update(titleID: Int64, status: TrackerStatus?, progress: Int?, score: Double?) async throws {
        with { state in
            guard let index = state.entries.firstIndex(where: { $0.titleId == titleID }) else { return }
            if let status { state.entries[index].status = status }
            if let score { state.entries[index].score = score }
            if let progress { Self.send(&state, state.entries[index].mediaId, .progressSent, String(progress), previous: String(state.entries[index].progress)) }
        }
    }
    func search(_ tracker: Tracker, query: String) async throws -> [TrackerSearchResult] {
        [
            TrackerSearchResult(tracker: tracker, mediaId: 10, title: query, altTitles: [], coverUrl: nil, format: "MANGA", chapters: 40, year: 2019, publishingStatus: "", listStatus: nil, listProgress: 0, listEntryId: nil),
            TrackerSearchResult(tracker: tracker, mediaId: 11, title: "\(query): Side Stories", altTitles: [], coverUrl: nil, format: "ONE_SHOT", chapters: 1, year: 2021, publishingStatus: "", listStatus: nil, listProgress: 0, listEntryId: nil),
        ]
    }
    func track(titleID: Int64, result: TrackerSearchResult, status: TrackerStatus?) async throws {
        with { $0.entries.append(Self.entry(result.mediaId, result.title, status ?? .reading, 0, result.chapters, titleID: titleID)) }
    }
    func removeEntry(titleID: Int64) async throws { with { $0.entries.removeAll { $0.titleId == titleID } } }
    func unlink(titleID: Int64) async throws {
        with { state in for index in state.entries.indices where state.entries[index].titleId == titleID { state.entries[index].titleId = nil } }
    }
    func forget(_ tracker: Tracker, mediaID: Int64) async throws { with { $0.entries.removeAll { $0.mediaId == mediaID } } }

    private func key(_ titleID: Int64, _ tracker: Tracker) -> String { "\(titleID) \(tracker.storageKey)" }

    func manualTrackers(titleID: Int64) async throws -> [ManualTracker] {
        with { state in
            Tracker.offered.filter { $0 != state.preferred }.map { tracker in
                let connected = state.accounts.contains(tracker)
                return ManualTracker(tracker: tracker, connected: connected, accountName: connected ? "reader" : nil, entry: state.manual[key(titleID, tracker)], localProgress: 0, behind: 0, scoreMax: 10, hasProgress: true)
            }
        }
    }
    func manualSearch(_ tracker: Tracker, query: String) async throws -> [ManualSearchResult] {
        [ManualSearchResult(tracker: tracker, remoteId: "20", title: query, altTitles: [], coverUrl: nil, format: "manga", chapters: 40, year: 2019, publishingStatus: "", listStatus: nil, listProgress: 0, listScore: 0)]
    }
    func manualTrack(titleID: Int64, tracker: Tracker, result: ManualSearchResult, status: TrackerStatus?) async throws -> ManualEntry {
        keep(titleID, tracker, ManualEntry(remoteId: result.remoteId, title: result.title, coverUrl: nil, status: status ?? .reading, progress: 0, score: 0, chapters: result.chapters, updatedAt: 0))
    }
    func manualSave(titleID: Int64, tracker: Tracker, status: TrackerStatus, progress: Int, score: Double) async throws -> ManualEntry {
        let old = with { $0.manual[key(titleID, tracker)] }
        return keep(titleID, tracker, ManualEntry(remoteId: old?.remoteId ?? "20", title: old?.title ?? "", coverUrl: nil, status: status, progress: UInt32(clamping: progress), score: score, chapters: old?.chapters ?? 0, updatedAt: 0))
    }
    private func keep(_ titleID: Int64, _ tracker: Tracker, _ entry: ManualEntry) -> ManualEntry {
        with { $0.manual[key(titleID, tracker)] = entry }
        return entry
    }
    func manualRefresh(titleID: Int64, tracker: Tracker) async throws -> ManualEntry? { with { $0.manual[key(titleID, tracker)] } }
    func manualStop(titleID: Int64, tracker: Tracker, removeFromList: Bool) async throws { with { $0.manual[key(titleID, tracker)] = nil } }

    func log(limit: Int) async throws -> [SyncLogItem] { with { $0.log } }
    func undo(_ id: Int64) async throws {
        with { state in if let index = state.log.firstIndex(where: { $0.id == id }) { state.log[index].undone = true } }
    }
    func link(_ tracker: Tracker, mediaID: Int64, sourceID: String, key: String) async throws -> Int64 {
        _ = try await client.title(sourceID: sourceID, key: key)
        let id = try await client.addToLibrary(sourceID: sourceID, key: key, folderIDs: [])
        with { state in if let index = state.entries.firstIndex(where: { $0.mediaId == mediaID }) { state.entries[index].titleId = id } }
        return id
    }
    func searchAgain(_ tracker: Tracker) async throws {}
}
