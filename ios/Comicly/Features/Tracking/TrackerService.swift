import Foundation

extension Tracker {
    /// The trackers every screen offers. MangaDex is not one of them (decision 30).
    static let offered: [Tracker] = [.aniList, .myAnimeList, .kitsu, .mangaUpdates, .mangaBaka]

    /// Trackers that sign in with a name and password; the others sign in on their own web page.
    var usesPassword: Bool { self == .kitsu || self == .mangaUpdates }

    /// What the stored token is called, as in the Windows and Android apps.
    var storageKey: String {
        switch self {
        case .aniList: "anilist"
        case .myAnimeList: "myanimelist"
        case .kitsu: "kitsu"
        case .mangaUpdates: "mangaupdates"
        case .mangaDex: "mangadex"
        case .mangaBaka: "mangabaka"
        }
    }

    /// MangaUpdates has no re-reading list.
    var statuses: [TrackerStatus] {
        let all: [TrackerStatus] = [.reading, .planning, .completed, .onHold, .dropped, .rereading]
        return self == .mangaUpdates ? all.filter { $0 != .rereading } : all
    }
}

extension TrackerStatus {
    var label: String {
        switch self {
        case .reading: String(localized: "Reading")
        case .planning: String(localized: "Plan to Read")
        case .completed: String(localized: "Completed")
        case .onHold: String(localized: "On Hold")
        case .dropped: String(localized: "Dropped")
        case .rereading: String(localized: "Rereading")
        }
    }
}

/// The core's tracker calls. Most of them need a real account and the network, so tests answer for the tracker.
protocol TrackerService: Sendable {
    func preferred() async throws -> Tracker
    func preferredChoices() async throws -> [Tracker]
    func setPreferred(_ tracker: Tracker) async throws
    func account(_ tracker: Tracker) async throws -> TrackerAccount?
    func signInURL(_ tracker: Tracker) async throws -> String
    func isRedirect(_ tracker: Tracker, url: String) async throws -> Bool
    func signIn(_ tracker: Tracker, url: String) async throws -> TrackerSignIn
    func signIn(_ tracker: Tracker, user: String, password: String) async throws -> TrackerSignIn
    func signOut(_ tracker: Tracker) async throws
    func use(token: String, for tracker: Tracker) async throws
    func sync(_ tracker: Tracker, force: Bool) async throws -> TrackerSyncResult?
    func overview(_ tracker: Tracker) async throws -> TrackerOverview
    func titles(_ tracker: Tracker) async throws -> [TrackedTitle]
    func queue(_ tracker: Tracker) async throws -> [SyncQueueItem]
    func export(_ tracker: Tracker) async throws -> String

    // A library title on the preferred tracker (M6).
    func entry(titleID: Int64) async throws -> TrackedTitle?
    func update(titleID: Int64, status: TrackerStatus?, progress: Int?, score: Double?) async throws
    func search(_ tracker: Tracker, query: String) async throws -> [TrackerSearchResult]
    func track(titleID: Int64, result: TrackerSearchResult, status: TrackerStatus?) async throws
    func removeEntry(titleID: Int64) async throws
    func unlink(titleID: Int64) async throws
    func forget(_ tracker: Tracker, mediaID: Int64) async throws

    // The trackers edited by hand.
    func manualTrackers(titleID: Int64) async throws -> [ManualTracker]
    func manualSearch(_ tracker: Tracker, query: String) async throws -> [ManualSearchResult]
    func manualTrack(titleID: Int64, tracker: Tracker, result: ManualSearchResult, status: TrackerStatus?) async throws -> ManualEntry
    func manualSave(titleID: Int64, tracker: Tracker, status: TrackerStatus, progress: Int, score: Double) async throws -> ManualEntry
    func manualRefresh(titleID: Int64, tracker: Tracker) async throws -> ManualEntry?
    func manualStop(titleID: Int64, tracker: Tracker, removeFromList: Bool) async throws

    // Sync center and Link titles.
    func log(limit: Int) async throws -> [SyncLogItem]
    func undo(_ id: Int64) async throws
    func link(_ tracker: Tracker, mediaID: Int64, sourceID: String, key: String) async throws -> Int64
    func searchAgain(_ tracker: Tracker) async throws
}

struct CoreTrackerService: TrackerService {
    let client: CoreClient

    func preferred() async throws -> Tracker { try await client.run { $0.preferredTracker() } }
    func preferredChoices() async throws -> [Tracker] { try await client.run { $0.preferredTrackerChoices() }.filter(Tracker.offered.contains) }
    func setPreferred(_ tracker: Tracker) async throws { try await client.run { try $0.setPreferredTracker(tracker: tracker) } }
    func account(_ tracker: Tracker) async throws -> TrackerAccount? { try await client.run { try $0.trackerAccount(tracker: tracker) } }
    func signInURL(_ tracker: Tracker) async throws -> String { try await client.run { try $0.trackerSignInUrl(tracker: tracker) } }
    func isRedirect(_ tracker: Tracker, url: String) async throws -> Bool { try await client.run { $0.trackerIsRedirect(tracker: tracker, url: url) } }
    func signIn(_ tracker: Tracker, url: String) async throws -> TrackerSignIn { try await client.run { try $0.trackerSignIn(tracker: tracker, callbackUrl: url) } }
    func signIn(_ tracker: Tracker, user: String, password: String) async throws -> TrackerSignIn {
        try await client.run { try $0.trackerSignInPassword(tracker: tracker, username: user, password: password) }
    }
    func signOut(_ tracker: Tracker) async throws { try await client.run { try $0.trackerSignOut(tracker: tracker) } }
    func use(token: String, for tracker: Tracker) async throws { try await client.run { $0.trackerUseToken(tracker: tracker, token: token) } }
    func sync(_ tracker: Tracker, force: Bool) async throws -> TrackerSyncResult? { try await client.run { try $0.trackerSync(tracker: tracker, force: force) } }
    func overview(_ tracker: Tracker) async throws -> TrackerOverview { try await client.run { try $0.trackerOverview(tracker: tracker) } }
    func titles(_ tracker: Tracker) async throws -> [TrackedTitle] { try await client.run { try $0.trackerTitles(tracker: tracker) } }
    func queue(_ tracker: Tracker) async throws -> [SyncQueueItem] { try await client.run { try $0.syncQueue(tracker: tracker) } }
    func export(_ tracker: Tracker) async throws -> String { try await client.run { try $0.trackerExport(tracker: tracker) } }

    func entry(titleID: Int64) async throws -> TrackedTitle? { try await client.run { try $0.trackerTitle(titleId: titleID) } }
    func update(titleID: Int64, status: TrackerStatus?, progress: Int?, score: Double?) async throws {
        try await client.run { try $0.trackerUpdate(titleId: titleID, status: status, progress: progress.map { UInt32(clamping: $0) }, score: score) }
    }
    func search(_ tracker: Tracker, query: String) async throws -> [TrackerSearchResult] { try await client.run { try $0.trackerSearch(tracker: tracker, query: query) } }
    func track(titleID: Int64, result: TrackerSearchResult, status: TrackerStatus?) async throws {
        try await client.run { try $0.trackerTrack(titleId: titleID, result: result, status: status) }
    }
    func removeEntry(titleID: Int64) async throws { try await client.run { try $0.trackerRemoveEntry(titleId: titleID) } }
    func unlink(titleID: Int64) async throws { try await client.run { try $0.trackerUnlink(titleId: titleID) } }
    func forget(_ tracker: Tracker, mediaID: Int64) async throws { try await client.run { try $0.trackerForget(tracker: tracker, mediaId: mediaID) } }

    func manualTrackers(titleID: Int64) async throws -> [ManualTracker] {
        try await client.run { try $0.manualTrackers(titleId: titleID) }.filter { Tracker.offered.contains($0.tracker) }
    }
    func manualSearch(_ tracker: Tracker, query: String) async throws -> [ManualSearchResult] { try await client.run { try $0.manualSearch(tracker: tracker, query: query) } }
    func manualTrack(titleID: Int64, tracker: Tracker, result: ManualSearchResult, status: TrackerStatus?) async throws -> ManualEntry {
        try await client.run { try $0.manualTrack(titleId: titleID, tracker: tracker, result: result, status: status) }
    }
    func manualSave(titleID: Int64, tracker: Tracker, status: TrackerStatus, progress: Int, score: Double) async throws -> ManualEntry {
        try await client.run { try $0.manualSave(titleId: titleID, tracker: tracker, status: status, progress: UInt32(clamping: progress), score: score) }
    }
    func manualRefresh(titleID: Int64, tracker: Tracker) async throws -> ManualEntry? { try await client.run { try $0.manualRefresh(titleId: titleID, tracker: tracker) } }
    func manualStop(titleID: Int64, tracker: Tracker, removeFromList: Bool) async throws {
        try await client.run { try $0.manualStop(titleId: titleID, tracker: tracker, removeFromList: removeFromList) }
    }

    func log(limit: Int) async throws -> [SyncLogItem] { try await client.run { try $0.syncLog(limit: UInt32(limit)) } }
    func undo(_ id: Int64) async throws { try await client.run { try $0.syncUndo(id: id) } }
    func link(_ tracker: Tracker, mediaID: Int64, sourceID: String, key: String) async throws -> Int64 {
        try await client.run { try $0.trackerLink(tracker: tracker, mediaId: mediaID, sourceId: sourceID, key: key) }
    }
    func searchAgain(_ tracker: Tracker) async throws { try await client.run { try $0.trackerSearchAgain(tracker: tracker) } }
}
