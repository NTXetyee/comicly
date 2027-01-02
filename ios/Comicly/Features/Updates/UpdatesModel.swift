import Foundation
import Observation

extension ChapterUpdate: @retroactive Identifiable {
    public var id: String { "\(sourceId)\u{1F}\(mangaKey)\u{1F}\(chapter.key)" }
    var ref: TitleRef { TitleRef(sourceID: sourceId, key: mangaKey, title: title, coverURL: coverUrl) }
}

/// Found updates of one calendar day.
struct UpdateDay: Identifiable, Equatable {
    let day: Date
    let items: [ChapterUpdate]
    var id: Date { day }

    static func group(_ items: [ChapterUpdate], calendar: Calendar = .current) -> [UpdateDay] {
        Dictionary(grouping: items) { calendar.startOfDay(for: Date(timeIntervalSince1970: TimeInterval($0.foundAt))) }
            .sorted { $0.key > $1.key }
            .map { UpdateDay(day: $0.key, items: $0.value) }
    }
}

/// L10: the core's update feed, a page at a time.
@MainActor
@Observable
final class UpdatesModel {
    /// Newest first.
    private(set) var items: [ChapterUpdate] = []
    /// Chapters waiting in Downloads.
    private(set) var queued: Set<String> = []
    private(set) var isLoading = true
    private(set) var hasMore = false
    var isSelecting = false
    var selected: Set<String> = []
    var message: String?

    @ObservationIgnored private let client: CoreClient?
    @ObservationIgnored private let pageSize: Int
    @ObservationIgnored private var limit: Int
    @ObservationIgnored private var follower: Follower?
    @ObservationIgnored private lazy var reloader = Reloader { [weak self] in await self?.reload() }

    init(client: CoreClient?, pageSize: Int = 100) {
        self.client = client
        self.pageSize = pageSize
        limit = pageSize
        follower = Follower(client) { [weak self] event in
            switch event {
            case .libraryChanged, .historyChanged, .downloadsChanged, .chapterDownloaded: self?.reloader.request()
            default: break
            }
        }
    }

    var selectedItems: [ChapterUpdate] { items.filter { selected.contains($0.id) } }
    func canDownload(_ item: ChapterUpdate) -> Bool { !item.downloaded && item.sourceId != ownFilesID && !item.chapter.locked && !queued.contains(item.id) }

    func load() async { await reloader.reload() }

    /// The list reached its end.
    func loadMore() {
        guard hasMore else { return }
        hasMore = false
        limit += pageSize
        reloader.request()
    }

    private func reload() async {
        guard let client else { return }
        let size = limit
        do {
            let (found, waiting) = try await client.run { (try $0.chapterUpdates(limit: UInt32(size), offset: 0), try $0.downloads()) }
            items = found.uniqued(by: \.id)
            queued = Set(waiting.map { "\($0.sourceId)\u{1F}\($0.mangaKey)\u{1F}\($0.chapter.key)" })
            hasMore = found.count >= size
            selected.formIntersection(items.map(\.id))
        } catch {
            message = error.localizedDescription
        }
        isLoading = false
    }

    func toggle(_ id: String) { selected.formSymmetricDifference([id]) }
    func selectAll() { selected = Set(items.map(\.id)) }

    func select(_ id: String) {
        isSelecting = true
        selected = [id]
    }

    func endSelection() {
        isSelecting = false
        selected = []
    }

    /// Oldest first, so they download in reading order.
    func download(_ items: [ChapterUpdate]) async {
        await act(items.filter(canDownload).reversed()) { core, title, chapters in
            try core.enqueueDownloads(sourceId: title.sourceID, mangaKey: title.key, chapters: chapters.map(\.chapter))
        }
    }

    func mark(_ items: [ChapterUpdate], read: Bool) async {
        await act(items.filter { $0.read != read }) { core, title, chapters in
            try core.markRead(sourceId: title.sourceID, mangaKey: title.key, chapterKeys: chapters.map(\.chapter.key), read: read)
        }
    }

    /// Runs `action` once per title; one that fails doesn't hide the others. The rows show what changed.
    private func act(_ items: [ChapterUpdate], _ action: @escaping @Sendable (Core, TitleKey, [ChapterUpdate]) throws -> Void) async {
        endSelection()
        guard let client else { return }
        var order: [TitleKey] = []
        var byTitle: [TitleKey: [ChapterUpdate]] = [:]
        for item in items {
            let title = TitleKey(sourceID: item.sourceId, key: item.mangaKey)
            if byTitle[title] == nil { order.append(title) }
            byTitle[title, default: []].append(item)
        }
        for title in order {
            let chapters = byTitle[title] ?? []
            do { try await client.run { try action($0, title, chapters) } } catch { message = error.localizedDescription }
        }
        await load()
    }
}
