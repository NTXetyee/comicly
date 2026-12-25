import Foundation
import Observation

/// L11: shows the core's queue; every action is a core call (pausing through `DownloadPause`).
@MainActor
@Observable
final class DownloadsModel {
    private(set) var items: [DownloadItem] = []
    private(set) var covers: [TitleKey: String] = [:]
    private(set) var isLoading = true
    private(set) var usedBytes: UInt64 = 0
    var errorMessage: String?

    @ObservationIgnored private let client: CoreClient
    let pause: DownloadPause
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }

    init(client: CoreClient, pause: DownloadPause) {
        self.client = client
        self.pause = pause
        follower = Follower(client) { [weak self] event in
            guard let self else { return }
            switch event {
            case .downloadsChanged, .chapterDownloaded: reloader.request()
            case .downloadProgress(let id, let done, let total): items = DownloadQueue.with(progress: done, of: total, for: id, in: items)
            default: break
            }
        }
    }

    var sections: [DownloadSection] { DownloadSection.of(items) }
    var action: DownloadQueue.Action? { DownloadQueue.action(items, held: pause.held, userPaused: pause.userPaused) }
    var waitingForNetwork: Bool { pause.held.contains(.network) }

    func cover(_ item: DownloadItem) -> String? { covers[TitleKey(sourceID: item.sourceId, key: item.mangaKey)] }

    func load() async { await reloader.reload() }

    private func reload() async {
        await attempt {
            let queue = try await client.run { try $0.downloads() }
            if queue.contains(where: { covers[TitleKey(sourceID: $0.sourceId, key: $0.mangaKey)] == nil }) {
                // Queue items carry no cover: take it from the library or the history.
                let history = try await client.history(limit: 500).map { (TitleKey(sourceID: $0.sourceId, key: $0.key), $0.coverUrl) }
                let library = try await client.library(folderID: nil).map { (TitleKey(sourceID: $0.sourceID, key: $0.key), $0.coverURL) }
                covers = Dictionary((history + library).compactMap { key, url in url.map { (key, $0) } }) { $1 }
            }
            usedBytes = try await client.run { try $0.downloadSize(sourceId: nil, mangaKey: nil) }
            items = queue
        }
        isLoading = false
    }

    func togglePause() async {
        let action = action
        await attempt { if action == .resume { try await pause.userResume() } else { try await pause.userPause() } }
        // So the button and the rows show it before the next tap.
        await load()
    }

    func cancel(_ id: Int64) async { await attempt { try await client.run { try $0.cancelDownload(id: id) } } }
    func cancelAll() async { await attempt { try await client.run { try $0.cancelAllDownloads() } } }
    func retry(_ id: Int64) async { await attempt { try await client.run { try $0.retryDownload(id: id) } } }

    /// A failed item asked for a browser check: pass it, then retry (the check paused the queue).
    func passCheckAndRetry(_ item: DownloadItem) async {
        guard let url = item.error, await client.challenges.pass(url) != nil else { return }
        await attempt {
            try await client.run { try $0.retryDownload(id: item.id) }
            try await pause.userResume()
        }
    }

    /// Moves a waiting row in front of `target` (nil: to the end).
    func move(_ id: Int64, before target: Int64?) async {
        guard let (moved, index) = DownloadQueue.move(id, before: target, in: items) else { return }
        // Shown at once, so the dragged row doesn't jump back while the core answers.
        items = moved
        await attempt { try await client.run { try $0.moveDownload(id: id, toIndex: UInt32(index)) } }
    }

    private func attempt(_ body: () async throws -> Void) async {
        do { try await body() } catch { errorMessage = error.localizedDescription }
    }
}
