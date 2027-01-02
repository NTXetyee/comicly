import Foundation
import Testing
@testable import Comicly

/// Answers for the tracker: most calls need a real account.
final class FakeTrackerService: TrackerService, @unchecked Sendable {
    private let lock = NSLock()
    private var calls: [String] = []
    var log: [String] { lock.withLock { calls } }
    private func note(_ call: String) { lock.withLock { calls.append(call) } }

    // Set up before the test runs.
    var preferredTracker = Tracker.aniList
    var accounts: Set<Tracker> = [.aniList]
    var tracked: [TrackedTitle] = []
    var waiting: [SyncQueueItem] = []
    var found: [TrackerSearchResult] = []
    var manual: [ManualTracker] = []
    var manualFound: [ManualSearchResult] = []
    var fresh: ManualEntry?
    var failure: CoreFailure?
    var signInFailure: CoreFailure?
    var syncDelay: Duration = .zero
    var history: [SyncLogItem] = []

    private func check() throws { if let failure { throw failure } }

    func preferred() async throws -> Tracker { preferredTracker }
    func preferredChoices() async throws -> [Tracker] { [.aniList, .myAnimeList, .kitsu, .mangaUpdates] }
    func setPreferred(_ tracker: Tracker) async throws { try check(); note("prefer \(tracker)"); preferredTracker = tracker }
    func account(_ tracker: Tracker) async throws -> TrackerAccount? {
        accounts.contains(tracker) ? TrackerAccount(tracker: tracker, userId: 1, name: "reader", avatarUrl: nil, expiresAt: nil) : nil
    }
    func signInURL(_ tracker: Tracker) async throws -> String { "https://tracker.test/\(tracker)" }
    func isRedirect(_ tracker: Tracker, url: String) async throws -> Bool { url.hasPrefix("comicly://auth/") }
    func signIn(_ tracker: Tracker, url: String) async throws -> TrackerSignIn { try signedIn(tracker) }
    func signIn(_ tracker: Tracker, user: String, password: String) async throws -> TrackerSignIn { try signedIn(tracker) }
    private func signedIn(_ tracker: Tracker) throws -> TrackerSignIn {
        if let signInFailure { throw signInFailure }
        accounts.insert(tracker)
        return TrackerSignIn(account: TrackerAccount(tracker: tracker, userId: 1, name: "reader", avatarUrl: nil, expiresAt: nil), token: "token-\(tracker)")
    }
    func signOut(_ tracker: Tracker) async throws { note("sign out \(tracker)"); accounts.remove(tracker) }
    func use(token: String, for tracker: Tracker) async throws { note("use \(token)") }
    func sync(_ tracker: Tracker, force: Bool) async throws -> TrackerSyncResult? {
        note("sync \(tracker) \(force)")
        if syncDelay > .zero { try? await Task.sleep(for: syncDelay) }
        try check()
        return TrackerSyncResult(added: 2, updated: 0, flagged: 0, unlinked: 0, sent: 3, queued: 0, queueError: nil, backupPath: nil)
    }
    func overview(_ tracker: Tracker) async throws -> TrackerOverview { TrackerOverview(tracker: tracker, total: 3, linked: 1, needALook: 1, waiting: 1, removed: 0, folders: 6, pulled: true) }
    func titles(_ tracker: Tracker) async throws -> [TrackedTitle] { tracked }
    func queue(_ tracker: Tracker) async throws -> [SyncQueueItem] { waiting }
    func export(_ tracker: Tracker) async throws -> String { try check(); return "{}" }
    func entry(titleID: Int64) async throws -> TrackedTitle? { tracked.first { $0.titleId == titleID } }
    func update(titleID: Int64, status: TrackerStatus?, progress: Int?, score: Double?) async throws {
        try check()
        note("update \(status.map { "\($0)" } ?? "-") \(progress.map(String.init) ?? "-") \(score.map(scoreText) ?? "-")")
    }
    func search(_ tracker: Tracker, query: String) async throws -> [TrackerSearchResult] { try check(); note("search \(query)"); return found }
    func track(titleID: Int64, result: TrackerSearchResult, status: TrackerStatus?) async throws { note("track \(result.mediaId)") }
    func removeEntry(titleID: Int64) async throws { note("remove entry") }
    func unlink(titleID: Int64) async throws { note("unlink") }
    func forget(_ tracker: Tracker, mediaID: Int64) async throws { note("forget \(mediaID)"); tracked.removeAll { $0.mediaId == mediaID } }
    func manualTrackers(titleID: Int64) async throws -> [ManualTracker] { manual }
    func manualSearch(_ tracker: Tracker, query: String) async throws -> [ManualSearchResult] { note("manual search \(query)"); return manualFound }
    func manualTrack(titleID: Int64, tracker: Tracker, result: ManualSearchResult, status: TrackerStatus?) async throws -> ManualEntry { note("manual track \(result.remoteId)"); return entry() }
    func manualSave(titleID: Int64, tracker: Tracker, status: TrackerStatus, progress: Int, score: Double) async throws -> ManualEntry { note("manual save \(status) \(progress) \(scoreText(score))"); return entry() }
    func manualRefresh(titleID: Int64, tracker: Tracker) async throws -> ManualEntry? { try check(); return fresh }
    func manualStop(titleID: Int64, tracker: Tracker, removeFromList: Bool) async throws { note("manual stop \(removeFromList)") }
    func log(limit: Int) async throws -> [SyncLogItem] { history }
    func undo(_ id: Int64) async throws { note("undo \(id)") }
    func link(_ tracker: Tracker, mediaID: Int64, sourceID: String, key: String) async throws -> Int64 { note("link \(mediaID) \(key)"); return 99 }
    func searchAgain(_ tracker: Tracker) async throws { note("search again") }

    func entry(_ progress: UInt32 = 5) -> ManualEntry {
        ManualEntry(remoteId: "r", title: "T", coverUrl: nil, status: .reading, progress: progress, score: 7, chapters: 20, updatedAt: 0)
    }
}

func tracked(_ media: Int64, title: Int64? = nil, removed: Bool = false, progress: UInt32 = 4) -> TrackedTitle {
    TrackedTitle(tracker: .aniList, mediaId: media, title: "Entry \(media)", altTitles: [], coverUrl: nil, status: .reading, progress: progress, chapters: 20, score: 8.5, removed: removed, titleId: title)
}

@MainActor
struct TrackingTests {
    let client: CoreClient
    let service = FakeTrackerService()
    let tokens = MemoryTokenStore()
    let tracking: Tracking

    init() throws {
        client = try CoreClient.inMemory()
        tracking = Tracking(client: client, tokens: tokens, service: service)
    }

    @Test func storedTokensReachTheCoreBeforeASync() async {
        tokens.save("kept", for: .aniList)
        tracking.restoreTokens()
        await tracking.syncNow()
        #expect(service.log == ["use kept", "sync aniList true"])
        #expect(tracking.sync.result?.added == 2 && !tracking.sync.isRunning && tracking.sync.error == nil)
        #expect(tracking.sync.summary(.aniList)?.hasSuffix(": 2 new, 3 sent.") == true)
    }

    @Test func aRunningSyncIsJoinedUnlessMoreIsAsked() async {
        service.syncDelay = .milliseconds(50)
        let first = tracking.startSync(force: false)
        tracking.startSync(force: false)
        await tracking.startSync(force: true).value
        await first.value
        #expect(service.log == ["sync aniList false", "sync aniList true"])
    }

    @Test func aSignInStoresTheTokenAndSyncs() async {
        await tracking.finishSignIn(.aniList, redirect: "comicly://auth/anilist#access_token=x")
        #expect(tokens.load(.aniList) == "token-aniList" && tracking.signIn.done == .aniList)
        await waitUntil("synced") { tracking.sync.result != nil }
        await tracking.signIn(.kitsu, user: "a", password: "b")
        #expect(tokens.load(.kitsu) == "token-kitsu" && service.log.count == 1, "only the preferred tracker syncs")
    }

    @Test func aRefusedOrFailedSignInSaysWhy() async {
        await tracking.finishSignIn(.aniList, redirect: "comicly://auth/anilist?error=access_denied")
        #expect(tracking.signIn.failed == .aniList && tracking.signIn.error?.contains("didn’t allow") == true)
        service.signInFailure = CoreFailure(kind: .tracker, detail: "kitsu didn't accept that")
        await tracking.signIn(.kitsu, user: "a", password: "b")
        #expect(tracking.signIn.error == "Kitsu didn’t accept that.")
        #expect(tokens.load(.kitsu) == nil)
    }

    @Test func aStoppedSignInIsNoticed() async throws {
        service.failure = CoreFailure(kind: .trackerSignedOut, detail: "")
        await tracking.syncNow()
        #expect(tracking.sync.signInNeeded && tracking.sync.error == "Sign in to your tracker again.")
        tokens.save("x", for: .aniList)
        try await tracking.signOut(.aniList)
        #expect(tokens.load(.aniList) == nil && tracking.sync == SyncState())
    }

    @Test func settingsCountWhatIsLeftToDo() async {
        service.tracked = [tracked(1, title: 5), tracked(2), tracked(3), tracked(4, removed: true)]
        let model = TrackingModel(tracking: tracking)
        await model.load()
        #expect(model.listed == 3 && model.unlinked == 2 && model.removed == 1 && model.tokenLost == [.aniList] && model.signInNeeded)
        #expect(model.others == [.myAnimeList, .kitsu, .mangaUpdates, .mangaBaka])
        await model.switchTo(.kitsu)
        #expect(model.preferred == .kitsu && model.didSwitch)
        service.failure = CoreFailure(kind: .tracker, detail: "changes are waiting")
        await model.switchTo(.aniList)
        #expect(model.preferred == .kitsu && model.errorMessage == "Still on Kitsu. Changes are waiting.")
        service.failure = nil
        await model.backUp()
        #expect(model.backup?.lastPathComponent.hasPrefix("Kitsu manga list 20") == true)
    }

    // MARK: Tracking sheet

    func sheet() async throws -> TrackingSheetModel {
        let title = try await DemoTitle.open(client)
        let id = try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        service.tracked = service.tracked.map { entry in
            var entry = entry
            if entry.titleId != nil { entry.titleId = id }
            return entry
        }
        let model = TrackingSheetModel(tracking: tracking, titleID: id)
        await model.load()
        return model
    }

    @Test func savesOnlyWhatChanged() async throws {
        service.tracked = [tracked(1, title: 0)]
        let model = try await sheet()
        #expect(model.form == EntryForm(status: .reading, progress: 4, score: 8.5) && !model.canConfirm && !model.isFinding)
        model.form.progress = ""
        #expect(!model.canConfirm, "an empty field changes nothing")
        (model.form.progress, model.form.score) = ("6", "9,5")
        await model.confirm()
        #expect(service.log == ["update - 6 9.5"] && model.isClosed)
    }

    @Test func findsATitleThatIsNotOnTheListYet() async throws {
        service.found = [TrackerSearchResult(tracker: .aniList, mediaId: 7, title: "Found", altTitles: [], coverUrl: nil, format: "MANGA", chapters: 141, year: 2019, publishingStatus: "", listStatus: .reading, listProgress: 12, listEntryId: nil)]
        let model = try await sheet()
        await waitUntil("found by its name") { !model.search.results.isEmpty }
        #expect(model.search.results[0].detail == "Manga · 2019 · 141 ch. · on your list: Reading, Ch. 12")
        #expect(!model.canConfirm)
        model.search.selected = "7"
        await model.confirm()
        #expect(service.log.last == "track 7" && model.isClosed)
    }

    @Test func aHandEditedTrackerPrefillsWhatWasReadHere() async throws {
        let info = ManualTracker(tracker: .kitsu, connected: true, accountName: "a", entry: service.entry(), localProgress: 9, behind: 4, scoreMax: 10, hasProgress: true)
        service.fresh = service.entry(6)
        let model = try await sheet()
        model.openManual(info)
        #expect(model.manual?.form.progress == "9")
        await waitUntil("refreshed") { model.manual?.entry?.progress == 6 }
        #expect(model.canConfirm)
        model.manual?.form.score = "99"
        await model.confirm()
        #expect(service.log.contains("manual save reading 9 10") && model.manual == nil && !model.isClosed)
    }

    @Test func aHandEditedSearchNeedsThreeLetters() async throws {
        let model = try await sheet()
        model.openManual(ManualTracker(tracker: .mangaUpdates, connected: true, accountName: nil, entry: nil, localProgress: 0, behind: 0, scoreMax: 10, hasProgress: true))
        model.find("ab")
        #expect(model.manual?.search.message == "Type at least 3 letters.")
    }

    @Test func stopping() async throws {
        service.tracked = [tracked(1, title: 0)]
        let model = try await sheet()
        await model.stop(removeFromList: true)
        #expect(service.log == ["remove entry"] && model.isClosed)
        service.tracked = [tracked(1, title: 0, removed: true)]
        let gone = try await sheet()
        #expect(gone.isRemoved)
        await gone.stop(removeFromList: false)
        #expect(service.log.last?.hasPrefix("search") == true || service.log.contains("forget 1"))
        #expect(!gone.isClosed && gone.entry == nil)
    }

    // MARK: Link titles and Sync center

    @Test func linkingATitleToASource() async throws {
        service.tracked = [tracked(1), tracked(2, title: 3), tracked(3, removed: true)]
        let title = try await DemoTitle.open(client)
        try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
        let model = LinkTitlesModel(tracking: tracking)
        await model.load()
        #expect(model.unlinked.map(\.id) == [1] && model.linked.map(\.id) == [2] && model.removed.map(\.id) == [3] && model.untracked.count == 1)
        model.openLink(model.unlinked[0])
        model.link?.query = "Silent"
        model.search()
        await waitUntil("results") { model.link?.isSearching == false }
        let pick = try #require(model.link?.results.first)
        model.link?.selected = pick.id
        await model.confirmLink()
        #expect(model.link == nil && service.log.contains("link 1 \(pick.key)"))
    }

    @Test func theSyncCenterTellsAndUndoes() async {
        func item(_ kind: SyncLogKind, _ value: String, was previous: String? = nil, undone: Bool = false) -> SyncLogItem {
            SyncLogItem(id: 1, at: 1000, tracker: .aniList, mediaId: 1, titleId: 1, title: "Ashen", kind: kind, value: value, previous: previous, canUndo: true, undone: undone)
        }
        let now = Date(timeIntervalSince1970: 1000 + 300)
        #expect(item(.progressSent, "12").headline == "Ashen → Ch. 12")
        #expect(item(.progressSent, "12", was: "10").detail(now: now) == "Sent to AniList · AniList had 10 · 5 min ago")
        #expect(item(.progressSent, "9", was: "10").detail(now: now) == "Sent to AniList · lowered from 10 · 5 min ago")
        #expect(item(.statusPulled, "PAUSED", was: "CURRENT", undone: true).detail(now: now) == "Changed on AniList · was Reading · 5 min ago · undone")
        #expect(item(.added, "on_hold").detail(now: now) == "From AniList · On Hold · 5 min ago")
        service.history = [item(.progressPulled, "3"), item(.statusSent, "CURRENT")]
        let model = SyncCenterModel(tracking: tracking)
        await model.load()
        #expect(model.pushedAt == Date(timeIntervalSince1970: 1000))
        await model.undo(1)
        #expect(service.log == ["undo 1"] && model.undoing == nil)
    }
}

@MainActor
struct ChangeSourceTests {
    let client: CoreClient
    let title: DemoTitle
    let id: Int64

    init() async throws {
        client = try CoreClient.inMemory()
        title = try await DemoTitle.open(client)
        id = try await client.addToLibrary(sourceID: demoSource, key: title.key, folderIDs: [])
    }

    func match(_ score: Double, _ key: String, source: String = "a") -> MoveCandidate {
        let info = SourceInfo(id: source, name: source, lang: "en", languages: ["en"], version: 1, iconUrl: nil, contentRating: .safe, baseUrl: nil, installed: true, updateAvailable: false, preferred: false, listUrl: nil)
        return MoveCandidate(MigrationCandidate(sourceId: source, key: key, title: key, coverUrl: nil, score: score, inLibrary: nil), source: info)
    }

    @Test func aClearMatchIsAheadOnItsSource() {
        #expect([match(0.95, "x"), match(0.8, "y")].clearMatch?.match.key == "x")
        #expect([match(0.95, "x"), match(0.9, "y")].clearMatch == nil, "nearly as good: the user should look")
        #expect([match(0.95, "x"), match(0.94, "y", source: "b")].clearMatch?.match.key == "x")
        #expect([match(0.85, "x")].clearMatch == nil)
        #expect([match(0.5, "x")].merged([match(0.9, "y"), match(0.5, "z")]).map(\.match.key) == ["y", "x", "z"])
    }

    @Test func withoutAnotherSourceItSaysSo() async {
        let model = ChangeSourceModel(client: client, titleID: id)
        model.start()
        await waitUntil("searched") { !model.isSearching }
        #expect(model.noOtherSource && model.currentName == "Demo" && model.currentChapters == title.chapters.count && !model.canSwitch)
    }

    @Test func movesATitleWithItsReadChapters() async throws {
        try await client.installSource(id: "comicly.demo-ja")
        let (key, last) = (title.key, title.chapters.last!)
        try await client.run { try $0.markRead(sourceId: demoSource, mangaKey: key, chapterKeys: [last.key], read: true) }
        let model = ChangeSourceModel(client: client, titleID: id)
        model.start()
        await waitUntil("searched") { !model.isSearching }
        #expect(!model.candidates.isEmpty && model.failedSources.isEmpty)
        await waitUntil("counted") { model.candidates.allSatisfy { $0.chapters != nil } }
        model.selected = model.candidates[0].id
        await model.switchSource()
        let moved = try #require(model.moved)
        #expect(moved.sourceID == "comicly.demo-ja" && model.errorMessage == nil)
        #expect(try await client.library(folderID: nil).map(\.sourceID) == ["comicly.demo-ja"])
        #expect(try await client.run { try $0.chapterProgress(sourceId: moved.sourceID, mangaKey: moved.key) }.contains(where: \.read))
    }

    @Test func severalTitlesAreReviewedBeforeTheyMove() async throws {
        try await client.installSource(id: "comicly.demo-ja")
        let second = try await DemoTitle.open(client, index: 1)
        let other = try await client.addToLibrary(sourceID: demoSource, key: second.key, folderIDs: [])
        let model = MoveTitlesModel(client: client, titleIDs: [id, other])
        await model.load()
        #expect(model.targets == ["comicly.demo-ja"] && model.rows.count == 2)
        model.searchAll()
        await waitUntil("searched") { !model.isSearching }
        #expect(model.step == .review && model.rows.allSatisfy { !$0.candidates.isEmpty })
        model.choose(model.rows[0].candidates[0], for: id)
        model.choose(nil, for: other)
        #expect(model.toMove == 1 && model.rows[1].skipped)
        await model.move()
        #expect(model.step == .done && model.movedCount == 1 && model.rows[0].error == nil)
        #expect(Set(try await client.library(folderID: nil).map(\.sourceID)) == [demoSource, "comicly.demo-ja"])
    }

    @Test func severalTitlesWithNowhereToGoSaySo() async throws {
        let model = MoveTitlesModel(client: client, titleIDs: [id])
        await model.load()
        model.searchAll()
        #expect(model.noOtherSource && model.step == .pick)
        try await client.installSource(id: "comicly.demo-ja")
        let more = MoveTitlesModel(client: client, titleIDs: [id])
        await more.load()
        #expect(!more.noOtherSource)
    }

    @Test func aSourceThatCouldNotBeAskedIsNotCalledNotFound() async throws {
        let model = MoveTitlesModel(client: client, titleIDs: [id])
        await model.load()
        var row = model.rows[0]
        #expect(row.unsearched == nil)
        row.failedSources = ["Demo"]
        #expect(row.unsearched == "Couldn’t search Demo.")
        row.candidates = [match(0.5, "x")]
        #expect(row.unsearched == nil)
    }
}
