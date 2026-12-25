import Foundation

extension DownloadItem: @retroactive Identifiable {}

/// Pure reads of the core's queue. The core owns order, states and retries.
extension DownloadItem {
    /// A failed item whose error is the page of a browser check (B6).
    var isChallenge: Bool { state == .failed && error?.lowercased().hasPrefix("http") == true }
    var isRunning: Bool { state == .downloading || state == .upscaling }
    /// Waiting rows can be reordered; the one running and failed ones can't.
    var canMove: Bool { state == .queued || state == .paused || state == .waitingToUpscale }

    /// "Ashen Crown · Ch. 12"
    var name: String { "\(title) · \(chapter.shortName)" }

    /// The second line of a row.
    func detail(waitingForNetwork: Bool) -> String {
        switch state {
        case .upscaling:
            pageCount.map { String(localized: "Upscaling \(pagesDone) of \($0) pages · \(upscale)×") } ?? String(localized: "Upscaling · \(upscale)×")
        case .waitingToUpscale:
            String(localized: "Downloaded · waiting to upscale")
        case .downloading:
            pageCount.map { String(localized: "\(pagesDone) of \($0) pages") } ?? String(localized: "Starting")
        case .paused:
            waitingForNetwork ? String(localized: "Waiting for a connection") : String(localized: "Paused")
        case .queued:
            upscale > 0 ? String(localized: "Waiting · then upscaled \(upscale)×") : String(localized: "Waiting")
        case .failed:
            // The core's messages say what kind of failure it was; their text isn't shown.
            if isChallenge { String(localized: "The site asks for a quick browser check") }
            else if error?.contains("network error") == true { String(localized: "Failed · couldn’t get it from the server") }
            else if error?.contains("source") == true { String(localized: "Failed · the source couldn’t load it") }
            else { String(localized: "Failed") }
        }
    }

    var fraction: Double? { pageCount.flatMap { $0 > 0 ? Double(pagesDone) / Double($0) : nil } }
}

/// The queue in sections, in the order the core lists them.
struct DownloadSection: Identifiable, Equatable {
    enum Kind: Int, Sendable {
        case downloading, upscaling, waiting, failed

        var title: String {
            switch self {
            case .downloading: String(localized: "Downloading")
            case .upscaling: String(localized: "Upscaling")
            case .waiting: String(localized: "Waiting")
            case .failed: String(localized: "Failed")
            }
        }
    }

    let kind: Kind
    var items: [DownloadItem]
    var id: Kind { kind }

    static func of(_ items: [DownloadItem]) -> [DownloadSection] {
        var sections: [DownloadSection] = []
        for item in items {
            let kind: Kind = switch item.state {
            case .downloading: .downloading
            case .upscaling: .upscaling
            case .failed: .failed
            default: .waiting
            }
            if let index = sections.firstIndex(where: { $0.kind == kind }) { sections[index].items.append(item) }
            else { sections.append(DownloadSection(kind: kind, items: [item])) }
        }
        return sections
    }
}

enum DownloadQueue {
    enum Action: Sendable { case pause, resume }

    /// The queue button in the bar, or none when there's nothing to pause or resume.
    static func action(_ items: [DownloadItem], held: Set<HoldReason>, userPaused: Bool) -> Action? {
        let pending = items.filter { $0.state != .failed }
        if pending.isEmpty { return nil }
        // A queue the app holds still counts as running for the user: pressing pauses it for real.
        if !held.isEmpty { return .pause }
        if pending.contains(where: { $0.state == .paused }) { return .resume }
        // A paused chapter is listed as running until the pages on their way are in, which takes a slow server
        // a minute. When it's the only one, just the user's own pause tells.
        return userPaused && pending.allSatisfy(\.isRunning) ? .resume : .pause
    }

    /// Something the core is working on or about to: the app should be kept running. Paused and failed items
    /// don't count, nor do chapters waiting to be upscaled (that can wait for hours).
    static func hasActiveWork(_ items: [DownloadItem]) -> Bool {
        items.contains { $0.state == .queued || $0.isRunning }
    }

    /// Applies a progress report to its row. A late report must not wake a paused row.
    static func with(progress done: UInt32, of total: UInt32, for id: Int64, in items: [DownloadItem]) -> [DownloadItem] {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return items }
        var items = items
        switch items[index].state {
        case .queued, .downloading: items[index].state = .downloading
        case .waitingToUpscale, .upscaling: items[index].state = .upscaling
        case .paused, .failed: return items
        }
        items[index].pagesDone = done
        items[index].pageCount = total
        return items
    }

    /// Where a dragged row goes, as the core counts: the queue without failed items; the running one stays first.
    static func move(_ id: Int64, before target: Int64?, in items: [DownloadItem]) -> (items: [DownloadItem], index: Int)? {
        var queue = items.filter { $0.state != .failed }
        guard let from = queue.firstIndex(where: { $0.id == id }), queue[from].canMove, let first = queue.firstIndex(where: \.canMove) else { return nil }
        let item = queue.remove(at: from)
        let to = max(first, target.flatMap { target in queue.firstIndex { $0.id == target } } ?? queue.count)
        guard to != from else { return nil }
        queue.insert(item, at: to)
        return (queue + items.filter { $0.state == .failed }, to)
    }
}

/// Counts one batch of downloads, for a single notification when the queue empties.
struct FinishTally {
    struct Finished: Equatable, Sendable {
        let downloaded: Int
        let failed: Int

        var title: String { downloaded == 0 ? String(localized: "Downloads failed") : String(localized: "Downloads finished") }
        var text: String {
            [
                downloaded > 0 ? String(localized: "\(counted(downloaded, "chapter", "chapters")) downloaded") : nil,
                failed > 0 ? String(localized: "\(counted(failed, "download", "downloads")) failed") : nil,
            ].compactMap { $0 }.joined(separator: ", ")
        }
    }

    // An upscaled download reports twice (downloaded, upscaled): a set counts it once.
    private var downloaded: Set<String> = []
    private var oldFailures: Set<Int64>?

    mutating func downloaded(sourceID: String, mangaKey: String, chapterKey: String) {
        downloaded.insert("\(sourceID)\u{1F}\(mangaKey)\u{1F}\(chapterKey)")
    }

    /// nil while anything is still pending (paused included), or when there's nothing to say.
    mutating func queue(_ items: [DownloadItem]) -> Finished? {
        let failed = Set(items.filter { $0.state == .failed }.map(\.id))
        // A retried item may fail again and counts again.
        let old = oldFailures?.intersection(failed) ?? failed
        oldFailures = old
        guard items.count == failed.count else { return nil }
        let result = Finished(downloaded: downloaded.count, failed: failed.subtracting(old).count)
        downloaded = []
        oldFailures = failed
        return result.downloaded > 0 || result.failed > 0 ? result : nil
    }
}
