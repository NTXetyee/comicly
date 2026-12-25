import Foundation

/// One chapter as the title page shows it.
struct ChapterRow: Identifiable, Equatable, Sendable {
    let chapter: Chapter
    var progress: ChapterProgress?
    /// All pages are on disk (reads offline).
    var downloaded = false
    /// In the download queue: queued, downloading, paused or failed.
    var queueState: DownloadState?
    /// In the queue to be upscaled at this scale; 0 for a plain download or none.
    var queueUpscale = 0
    /// Saved upscaled at this scale; 0 when not.
    var upscaledScale = 0
    /// How far the running download is, 0 to 1; nil before the page count is known.
    var downloadFraction: Double?
    /// Where Start / Continue opens.
    var isResume = false

    var id: String { chapter.key }
    var isRead: Bool { progress?.read == true }
    var locked: Bool { chapter.locked }

    /// Page (1-based) of a chapter in progress; nil otherwise.
    var pageInProgress: Int? {
        guard let progress, !progress.read, progress.page > 0 else { return nil }
        return Int(progress.page) + 1
    }

    /// "Download" would change something.
    var canDownload: Bool { !downloaded && queueState == nil && !locked }
    /// "Download upscaled" would change something: not upscaled or on its way to it.
    var canDownloadUpscaled: Bool { upscaledScale == 0 && queueUpscale == 0 && !locked }
}

/// W5.6: the chapter actions that apply to some chapters. An action shows when it changes at least one
/// of them (Download for one not downloaded or queued, Mark unread for one read or started…).
struct ChapterActions: Equatable, Sendable {
    var download = false
    var downloadUpscaled = false
    var deleteDownload = false
    var markRead = false
    var markUnread = false

    /// `canUpscale`: this device can upscale (M4); "Download upscaled" shows only then.
    init(_ rows: [ChapterRow], canUpscale: Bool = false) {
        download = rows.contains(where: \.canDownload)
        downloadUpscaled = canUpscale && rows.contains(where: \.canDownloadUpscaled)
        deleteDownload = rows.contains(where: \.downloaded)
        markRead = rows.contains { !$0.isRead }
        markUnread = rows.contains { $0.isRead || $0.pageInProgress != nil }
    }
}

extension ResumePoint {
    /// The big button: "Start reading", or "Continue · Chapter 98".
    var label: String {
        started ? String(localized: "Continue · \(chapter.displayName)") : String(localized: "Start reading")
    }
}
