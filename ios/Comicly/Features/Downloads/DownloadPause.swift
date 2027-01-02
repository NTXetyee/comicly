import Foundation
import Observation

/// Why the app itself (not the user) holds the queue.
enum HoldReason: String, CaseIterable, Sendable {
    /// No network.
    case network
    /// iPadOS ended the time the app has in the background. Over when the app is opened.
    case system
}

/// The one place that pauses and resumes the queue, so that the app only ever resumes a pause of its own:
/// never one the user (or the core, for a browser check) made. What has to survive the app is kept in
/// `defaults`: the core only remembers that the queue is paused, not by whom.
@MainActor
@Observable
final class DownloadPause {
    /// The reasons the app is holding the queue right now.
    private(set) var held: Set<HoldReason>
    /// The user paused the queue. The core shows that only once the chapter it was working on has stopped.
    private(set) var userPaused: Bool {
        didSet { defaults.set(userPaused, forKey: "downloads.userPaused") }
    }

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let now: () -> Date
    @ObservationIgnored private var blocked: Set<HoldReason> = []
    @ObservationIgnored private var failedAt: [Int64: Date] = [:]
    @ObservationIgnored private var observed = false
    @ObservationIgnored private var last: Task<Void, any Error>?

    private static let recentFailure: TimeInterval = 15

    init(client: CoreClient, defaults: UserDefaults = .standard, now: @escaping () -> Date = Date.init) {
        self.client = client
        self.defaults = defaults
        self.now = now
        held = Set((defaults.stringArray(forKey: "downloads.held") ?? []).compactMap(HoldReason.init))
        userPaused = defaults.bool(forKey: "downloads.userPaused")
    }

    private var failedBefore: Set<String> {
        get { Set(defaults.stringArray(forKey: "downloads.failedBefore") ?? []) }
        set { defaults.set(Array(newValue), forKey: "downloads.failedBefore") }
    }

    private func hold(_ reasons: Set<HoldReason>) {
        defaults.set(reasons.map(\.rawValue), forKey: "downloads.held")
        held = reasons
    }

    /// One change at a time, in the order they were asked for.
    private func inTurn(_ body: @escaping @MainActor () async throws -> Void) async throws {
        let before = last
        let task = Task {
            _ = await before?.result
            try await body()
        }
        last = task
        try await task.value
    }

    /// Call with every queue change: remembers when each item failed.
    func observe(_ items: [DownloadItem]) {
        let failed = Set(items.filter { $0.state == .failed }.map(\.id))
        failedAt = failedAt.filter { failed.contains($0.key) }
        // What was already failed when the app first looked is old news.
        for id in failed where failedAt[id] == nil { failedAt[id] = observed ? now() : .distantPast }
        observed = true
    }

    /// `reason` applies now: the queue waits, unless somebody else already paused it.
    func block(_ reason: HoldReason) async throws {
        try await inTurn { [self] in
            blocked.insert(reason)
            if !held.isEmpty {
                hold(held.union([reason]))
                try await client.run { try $0.pauseDownloads() }
                return
            }
            let items = try await client.run { try $0.downloads() }
            let pending = items.filter { $0.state != .failed }
            // An item listed as queued means the core isn't paused, whatever the user paused before.
            // (A running one proves nothing: it winds down for a while after a pause.)
            if pending.contains(where: { $0.state == .queued }) { userPaused = false }
            if userPaused || pending.contains(where: { $0.state == .paused }) { return }
            // Failures of the last seconds are the lost connection's too, not older ones.
            let since = now().addingTimeInterval(-Self.recentFailure)
            failedBefore = Set(items.filter { $0.state == .failed && (failedAt[$0.id] ?? (observed ? now() : .distantPast)) <= since }.map { String($0.id) })
            hold([reason])
            try await client.run { try $0.pauseDownloads() }
        }
    }

    /// `reason` is over. Resumes only when nothing else holds the app's own pause.
    func unblock(_ reason: HoldReason) async throws {
        try await inTurn { [self] in
            blocked.remove(reason)
            guard held.contains(reason) else { return }
            hold(held.subtracting([reason]))
            guard held.isEmpty else { return }
            // Chapters that failed while the app held the queue (the lost connection) go back in.
            let before = failedBefore
            failedBefore = []
            try await client.run { core in
                for item in try core.downloads() where item.state == .failed && !item.isChallenge && !before.contains(String(item.id)) {
                    try core.retryDownload(id: item.id)
                }
                try core.resumeDownloads()
            }
        }
    }

    /// "Pause all": the user's pause, which the app never lifts.
    func userPause() async throws {
        try await inTurn { [self] in
            userPaused = true
            hold([])
            try await client.run { try $0.pauseDownloads() }
        }
    }

    /// "Resume all". While something still blocks (no network) the queue stays paused as the app's own and
    /// starts by itself later.
    func userResume() async throws {
        try await inTurn { [self] in
            userPaused = false
            hold(blocked)
            let wait = !blocked.isEmpty
            try await client.run { if wait { try $0.pauseDownloads() } else { try $0.resumeDownloads() } }
        }
    }
}
