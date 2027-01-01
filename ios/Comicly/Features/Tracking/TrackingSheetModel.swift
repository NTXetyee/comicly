import Foundation
import Observation

/// Status, chapters and score as typed. An empty number field changes nothing.
struct EntryForm: Equatable, Sendable {
    var status = TrackerStatus.reading
    var progress = "0"
    var score = "0"

    init() {}

    init(status: TrackerStatus, progress: Int, score: Double) {
        self.status = status
        self.progress = String(progress)
        self.score = scoreText(score)
    }

    var progressValue: Int? { Int(progress.trimmingCharacters(in: .whitespaces)).flatMap { $0 >= 0 ? $0 : nil } }
    var scoreValue: Double? {
        Double(score.trimmingCharacters(in: .whitespaces).replacingOccurrences(of: ",", with: ".")).flatMap { $0 >= 0 ? $0 : nil }
    }

    func differs(from status: TrackerStatus, _ progress: Int, _ score: Double) -> Bool {
        self.status != status || progressValue.map { $0 != progress } ?? false || scoreValue.map { $0 != score } ?? false
    }
}

extension TrackedTitle {
    var form: EntryForm { EntryForm(status: status, progress: Int(progress), score: score) }
}

/// A title found on a tracker, preferred or edited by hand.
struct FoundTitle: Identifiable, Equatable, Sendable {
    enum Origin: Equatable, Sendable { case preferred(TrackerSearchResult), manual(ManualSearchResult) }

    let id: String
    let title: String
    let coverURL: String?
    /// "Manga · 2019 · 141 ch. · on your list: Reading, Ch. 12"
    let detail: String
    let origin: Origin

    init(_ r: TrackerSearchResult) {
        (id, title, coverURL, origin) = (String(r.mediaId), r.title, r.coverUrl, .preferred(r))
        detail = Self.detail(r.format, r.year, r.chapters, r.listStatus, r.listProgress)
    }

    init(_ r: ManualSearchResult) {
        (id, title, coverURL, origin) = (r.remoteId, r.title, r.coverUrl, .manual(r))
        detail = Self.detail(r.format, r.year, r.chapters, r.listStatus, r.listProgress)
    }

    private static func detail(_ format: String, _ year: Int32?, _ chapters: UInt32, _ status: TrackerStatus?, _ progress: UInt32) -> String {
        let kind: String? = switch format.uppercased() {
        case "": nil
        case "MANGA": String(localized: "Manga")
        case "ONE_SHOT", "ONESHOT": String(localized: "One-shot")
        case "NOVEL": String(localized: "Novel")
        default: format.contains("_") || format == format.uppercased() ? format.replacingOccurrences(of: "_", with: " ").capitalized : format
        }
        return [
            kind,
            year.map { String($0) },
            chapters > 0 ? String(localized: "\(chapters) ch.") : nil,
            status.map { String(localized: "on your list: \($0.label), Ch. \(progress)") },
        ].compactMap { $0 }.joined(separator: " · ")
    }
}

struct TrackerSearch: Equatable, Sendable {
    var query = ""
    var results: [FoundTitle] = []
    var selected: String?
    /// nil: the core decides.
    var status: TrackerStatus?
    var isSearching = false
    /// Why there is nothing to pick.
    var message: String?
    var didSearch = false

    var pick: FoundTitle? { results.first { $0.id == selected } }
}

/// M7 (edit) or M8 (find) on a tracker edited by hand. Nothing is sent until Save or Track.
struct ManualPage: Equatable, Sendable {
    let info: ManualTracker
    var entry: ManualEntry?
    var form = EntryForm()
    var search = TrackerSearch()
    var note: String?

    var tracker: Tracker { info.tracker }
    /// Against what the tracker has: the chapters read here count as a change.
    var isChanged: Bool { entry.map { form.differs(from: $0.status, Int($0.progress), $0.score) } ?? false }
}

/// M6 tracking sheet of one library title.
@MainActor
@Observable
final class TrackingSheetModel {
    enum SendState: Sendable { case synced, sending, waiting }

    private(set) var isLoading = true
    private(set) var title = ""
    private(set) var preferred = Tracker.aniList
    private(set) var signedIn = false
    private(set) var entry: TrackedTitle?
    private(set) var send = SendState.synced
    private(set) var others: [ManualTracker] = []
    private(set) var isBusy = false
    /// Saved, tracked or stopped: the sheet closes and the title page shows it.
    private(set) var isClosed = false
    var form = EntryForm()
    var search = TrackerSearch()
    /// The page of a tracker edited by hand, when open.
    var manual: ManualPage?
    var errorMessage: String?

    @ObservationIgnored private let tracking: Tracking
    @ObservationIgnored private let titleID: Int64
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }
    @ObservationIgnored private var searching: Task<Void, Never>?
    @ObservationIgnored private var refreshing: Task<Void, Never>?
    private var service: any TrackerService { tracking.service }

    init(tracking: Tracking, titleID: Int64) {
        self.tracking = tracking
        self.titleID = titleID
        follower = Follower(tracking.client) { [weak self] event in if event == .trackersChanged { self?.reloader.request() } }
    }

    var isRemoved: Bool { entry?.removed == true }
    /// M8 on the preferred tracker: the title isn't on it yet.
    var isFinding: Bool { signedIn && entry == nil }
    var isChanged: Bool { entry.map { !$0.removed && form.differs(from: $0.status, Int($0.progress), $0.score) } ?? false }
    /// AniList takes the score in the user's own format; the others out of 10.
    var scoreMax: Int { preferred == .aniList || preferred == .mangaBaka ? 100 : 10 }

    /// What the primary button does now: nil when it has nothing to do.
    var canConfirm: Bool {
        if isBusy { return false }
        if let manual { return manual.entry != nil ? manual.isChanged : manual.search.pick != nil }
        return entry != nil ? isChanged : search.pick != nil
    }

    func load() async { await reloader.reload() }

    private func reload() async {
        do {
            let preferred = try await service.preferred()
            let signedIn = try await service.account(preferred) != nil
            let entry = try await service.entry(titleID: titleID)
            var waiting: [SyncQueueItem] = []
            if let entry, signedIn { waiting = try await service.queue(preferred).filter { $0.mediaId == entry.mediaId } }
            let others = try await service.manualTrackers(titleID: titleID)
            title = try await tracking.client.library(folderID: nil).first { $0.id == titleID }?.name ?? title
            // What the user has typed stays; an untouched form follows the entry.
            let untouched = self.entry.map { form == $0.form } ?? true
            if let entry, untouched { form = entry.form }
            (self.preferred, self.signedIn, self.entry, self.others) = (preferred, signedIn, entry, others)
            send = waiting.isEmpty ? .synced : waiting.contains { $0.error != nil } ? .waiting : .sending
            // Not while another tracker's page is open: that one has its own search.
            if manual == nil, isFinding, !search.didSearch { find(title) }
        } catch {
            errorMessage = error.localizedDescription
        }
        isLoading = false
    }

    // MARK: Finding

    /// Searches the tracker whose page is open; `query` defaults to what is typed.
    func find(_ query: String? = nil) {
        let page = manual?.tracker
        let tracker = page ?? preferred
        let text = (query ?? manual?.search.query ?? search.query).trimmingCharacters(in: .whitespacesAndNewlines)
        searching?.cancel()
        update(page) { $0 = TrackerSearch(query: text, status: $0.status, didSearch: true) }
        if text.isEmpty { return }
        if page != nil, text.count < 3 {
            update(page) { $0.message = String(localized: "Type at least 3 letters.") }
            return
        }
        update(page) { $0.isSearching = true }
        searching = Task {
            do {
                let found = page == nil
                    ? try await service.search(tracker, query: text).map(FoundTitle.init)
                    : try await service.manualSearch(tracker, query: text).map(FoundTitle.init)
                if Task.isCancelled { return }
                update(page) {
                    $0.results = found
                    $0.message = found.isEmpty ? String(localized: "Nothing found on \(tracker.displayName). Try another name.") : nil
                }
            } catch {
                if Task.isCancelled { return }
                update(page) { $0.message = error.localizedDescription }
            }
            update(page) { $0.isSearching = false }
        }
    }

    /// The search of a tracker's own page, or the preferred tracker's.
    private func update(_ page: Tracker?, _ change: (inout TrackerSearch) -> Void) {
        if page == nil { change(&search) } else if manual?.tracker == page { change(&manual!.search) }
    }

    // MARK: Changing

    /// The primary button: Save the entry, or Track the picked result.
    func confirm() async {
        guard canConfirm else { return }
        let titleID = titleID
        if let page = manual {
            if let entry = page.entry {
                let score = min(page.form.scoreValue ?? entry.score, Double(page.info.scoreMax))
                await act {
                    _ = try await $0.manualSave(titleID: titleID, tracker: page.tracker, status: page.form.status, progress: page.form.progressValue ?? Int(entry.progress), score: score)
                    self.closeManual()
                }
            } else if case .manual(let result)? = page.search.pick?.origin {
                await act {
                    _ = try await $0.manualTrack(titleID: titleID, tracker: page.tracker, result: result, status: page.search.status)
                    self.closeManual()
                }
            }
        } else if let entry {
            let status = form.status == entry.status ? nil : form.status
            let progress = form.progressValue.flatMap { $0 == Int(entry.progress) ? nil : $0 }
            let score = form.scoreValue.flatMap { $0 == entry.score ? nil : min($0, Double(scoreMax)) }
            await act {
                try await $0.update(titleID: titleID, status: status, progress: progress, score: score)
                self.isClosed = true
            }
        } else if case .preferred(let result)? = search.pick?.origin {
            let status = search.status
            await act {
                try await $0.track(titleID: titleID, result: result, status: status)
                self.isClosed = true
            }
        }
    }

    /// Stops tracking on the open page's tracker, or else on the preferred one.
    func stop(removeFromList: Bool) async {
        let titleID = titleID
        if let page = manual {
            await act {
                try await $0.manualStop(titleID: titleID, tracker: page.tracker, removeFromList: removeFromList)
                self.closeManual()
            }
        } else if let entry {
            await act {
                if entry.removed {
                    // Gone from the tracker already: only this device still keeps it.
                    try await $0.forget(entry.tracker, mediaID: entry.mediaId)
                    await self.load()
                } else {
                    if removeFromList { try await $0.removeEntry(titleID: titleID) } else { try await $0.unlink(titleID: titleID) }
                    self.isClosed = true
                }
            }
        }
    }

    private func act(_ body: (any TrackerService) async throws -> Void) async {
        isBusy = true
        errorMessage = nil
        do { try await body(service) } catch { errorMessage = error.localizedDescription }
        isBusy = false
    }

    // MARK: Trackers edited by hand

    func openManual(_ info: ManualTracker) {
        // A search that didn't finish starts again when the user comes back.
        if search.isSearching { (search.isSearching, search.didSearch) = (false, false) }
        searching?.cancel()
        errorMessage = nil
        manual = ManualPage(info: info, entry: info.entry, form: info.entry.map { Self.prefill($0, info) } ?? EntryForm(), search: TrackerSearch(query: title))
        if let entry = info.entry { refreshManual(info, saved: entry) } else { find(title) }
    }

    /// M7: the chapters read here are prefilled when they are ahead.
    private static func prefill(_ entry: ManualEntry, _ info: ManualTracker) -> EntryForm {
        EntryForm(status: entry.status, progress: Int(max(entry.progress, info.localProgress)), score: entry.score)
    }

    /// Shows what the tracker has now; when it can't be read, what was saved here stays.
    private func refreshManual(_ info: ManualTracker, saved: ManualEntry) {
        refreshing?.cancel()
        refreshing = Task {
            do {
                let fresh = try await service.manualRefresh(titleID: titleID, tracker: info.tracker)
                guard !Task.isCancelled, manual?.tracker == info.tracker else { return }
                if let fresh {
                    if manual?.form == Self.prefill(saved, info) { manual?.form = Self.prefill(fresh, info) }
                    manual?.entry = fresh
                } else {
                    manual?.entry = nil
                    manual?.note = String(localized: "This title isn’t on your \(info.tracker.displayName) list anymore. Track it again to add it.")
                    find(title)
                }
            } catch {
                guard !Task.isCancelled, manual?.tracker == info.tracker else { return }
                manual?.note = String(localized: "Showing what was saved last. \(error.localizedDescription)")
            }
        }
    }

    func closeManual() {
        refreshing?.cancel()
        searching?.cancel()
        manual = nil
        errorMessage = nil
        reloader.request()
    }
}
