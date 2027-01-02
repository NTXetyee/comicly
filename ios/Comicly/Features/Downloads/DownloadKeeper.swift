import BackgroundTasks
import Foundation
import Observation
import UIKit

/// Keeps downloads going when the app is left, and says when they are done.
///
/// The core downloads on its own threads, which stop when iPadOS suspends the app. On iPadOS 26 a "continued processing"
/// task, asked for while the app is in front, keeps it running and shows the progress; older systems, or when iPadOS says no,
/// give half a minute. When the time is up the queue is held, and goes on when the app is opened.
@MainActor
@Observable
final class DownloadKeeper {
    let pause: DownloadPause

    @ObservationIgnored private let client: CoreClient
    @ObservationIgnored private let notifications: Notifications
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.look() }
    @ObservationIgnored private var tally = FinishTally()
    @ObservationIgnored private var items: [DownloadItem] = []
    @ObservationIgnored private var inFront = true
    /// The half minute after leaving.
    @ObservationIgnored private var grace = UIBackgroundTaskIdentifier.invalid
    /// iPadOS 26's task, and whether one was asked for.
    @ObservationIgnored private var running: BGTask?
    @ObservationIgnored private var isAsked = false
    /// The task's name that iPadOS accepted; nil when it accepts none.
    @ObservationIgnored private var taskID: String?
    /// Chapters finished since the task started, for its progress.
    @ObservationIgnored private var finished = 0

    /// The name has to begin with the app's bundle id, which AltStore changes when it signs ("app.comicly.<team>"). The
    /// Info.plist allows both names.
    static let taskIDs = [Bundle.main.bundleIdentifier.map { "\($0).downloads" }, "app.comicly.downloads"].compactMap { $0 }.uniqued { $0 }

    init(client: CoreClient, notifications: Notifications, defaults: UserDefaults) {
        self.client = client
        self.notifications = notifications
        pause = DownloadPause(client: client, defaults: defaults)
    }

    func start() async {
        if #available(iOS 26, *) {
            // Asking for a name that wasn't registered ends the app: only one that was accepted is ever used.
            taskID = Self.taskIDs.first { name in
                BGTaskScheduler.shared.register(forTaskWithIdentifier: name, using: .main) { [weak self] task in
                    MainActor.assumeIsolated { self?.began(task) }
                }
            }
        }
        follower = Follower(client) { [weak self] event in
            guard let self else { return }
            switch event {
            case .downloadsChanged:
                reloader.request()
            case .chapterDownloaded(let source, let manga, let chapter):
                tally.downloaded(sourceID: source, mangaKey: manga, chapterKey: chapter)
                finished += 1
            case .downloadProgress(let id, let done, let total):
                items = DownloadQueue.with(progress: done, of: total, for: id, in: items)
                tellProgress()
            default:
                break
            }
        }
        await reloader.reload()
    }

    private func look() async {
        guard let queue = try? await client.run({ try $0.downloads() }) else { return }
        items = queue
        pause.observe(queue)
        if let done = tally.queue(queue), !inFront { notifications.post(.downloads, title: done.title, text: done.text) }
        let isActive = DownloadQueue.hasActiveWork(queue) && pause.held.isEmpty
        if isActive, inFront { askToContinue() }
        if !isActive { finish() }
        tellProgress()
    }

    func networkChanged(_ online: Bool) async {
        if online { try? await pause.unblock(.network) } else { try? await pause.block(.network) }
        reloader.request()
    }

    func opened() async {
        inFront = true
        endGrace()
        try? await pause.unblock(.system)
        reloader.request()
    }

    /// The app goes to the background.
    func leaving() {
        inFront = false
        guard DownloadQueue.hasActiveWork(items), pause.held.isEmpty, grace == .invalid else { return }
        grace = UIApplication.shared.beginBackgroundTask(withName: "downloads") { [weak self] in
            MainActor.assumeIsolated { self?.timeIsUp() }
        }
    }

    /// The half minute is over. With iPadOS 26's task running, the app goes on without it.
    private func timeIsUp() {
        if running != nil { return endGrace() }
        hold { self.endGrace() }
    }

    private func hold(then done: @escaping () -> Void) {
        Task {
            if !inFront { try? await pause.block(.system) }
            done()
        }
    }

    private func endGrace() {
        guard grace != .invalid else { return }
        UIApplication.shared.endBackgroundTask(grace)
        grace = .invalid
    }

    // MARK: iPadOS 26

    private func askToContinue() {
        guard #available(iOS 26, *), let taskID, running == nil, !isAsked, let text = progressText else { return }
        Task { await notifications.ask() }
        let request = BGContinuedProcessingTaskRequest(identifier: taskID, title: String(localized: "Downloading"), subtitle: text)
        request.strategy = .queue
        do {
            try BGTaskScheduler.shared.submit(request)
            isAsked = true
        } catch {
            // Without it, downloads have the half minute.
            self.taskID = nil
        }
    }

    private func began(_ task: BGTask) {
        running = task
        finished = 0
        task.expirationHandler = { @Sendable [weak self] in
            Task { @MainActor [weak self] in
                // iPadOS needs the time, or the user ended it from the progress notice.
                self?.hold { self?.finish(success: false) }
            }
        }
        reloader.request()
    }

    private func finish(success: Bool = true) {
        isAsked = false
        running?.setTaskCompleted(success: success)
        running = nil
    }

    private var progressText: String? {
        let left = items.count { $0.state != .failed }
        guard left > 0, let current = items.first(where: \.isRunning) ?? items.first(where: { $0.state == .queued }) else { return nil }
        return left > 1 ? String(localized: "\(current.name) · \(left) left") : current.name
    }

    private func tellProgress() {
        guard #available(iOS 26, *), let task = running as? BGContinuedProcessingTask else { return }
        let left = items.count { $0.state != .failed }
        // In hundredths of a chapter, so the bar moves within one too.
        task.progress.totalUnitCount = Int64(max(finished + left, 1) * 100)
        task.progress.completedUnitCount = Int64(Double(finished * 100) + (items.first(where: \.isRunning)?.fraction ?? 0) * 100)
        if let text = progressText { task.updateTitle(String(localized: "Downloading"), subtitle: text) }
    }
}
