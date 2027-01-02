import Foundation

/// A library folder as the UI sees it.
struct FolderItem: Identifiable, Hashable, Sendable {
    let id: Int64
    var name: String
    /// Tracker-status folders follow the preferred tracker and can't be renamed or deleted.
    let isTrackerFolder: Bool
    /// reading, planning, completed, on_hold, dropped, rereading (tracker folders only)
    let statusKey: String?
    var titleCount: Int

    init(id: Int64, name: String, isTrackerFolder: Bool, statusKey: String?, titleCount: Int) {
        self.id = id
        self.name = name
        self.isTrackerFolder = isTrackerFolder
        self.statusKey = statusKey
        self.titleCount = titleCount
    }

    init(_ folder: Folder) {
        self.init(
            id: folder.id,
            // A tracker's folders can't be renamed, so their names are the app's own words.
            name: folder.kind == .trackerStatus ? Bundle.main.localizedString(forKey: folder.name, value: nil, table: nil) : folder.name,
            isTrackerFolder: folder.kind == .trackerStatus,
            statusKey: folder.statusKey,
            titleCount: Int(folder.titleCount)
        )
    }

    /// SF Symbol for the folder in the iPad sidebar and in Settings › Library › Folders.
    var systemImage: String {
        switch statusKey {
        case "reading": "book"
        case "planning": "bookmark"
        case "completed": "checkmark.circle"
        case "on_hold": "pause.circle"
        case "dropped": "xmark.circle"
        case "rereading": "arrow.counterclockwise.circle"
        default: "folder"
        }
    }
}

/// A title in the library grid.
struct LibraryEntry: Identifiable, Hashable, Sendable {
    let id: Int64
    let name: String
    let coverURL: String?
    let sourceID: String
    /// The title's key at its source (opens the title page).
    let key: String
    let unreadCount: Int
    let downloadedCount: Int
    /// Linked to an entry on the preferred tracker.
    let tracked: Bool
    /// Its entry is gone from the tracker's list (kept here and flagged, decision 24).
    let trackerRemoved: Bool
    /// It came with a backup, and its source isn't here.
    let needsSource: Bool

    init(_ item: LibraryItem) {
        id = item.titleId
        name = item.name
        coverURL = item.coverUrl
        sourceID = item.sourceId
        key = item.key
        unreadCount = Int(item.unreadCount)
        downloadedCount = Int(item.downloadedCount)
        tracked = item.tracked
        trackerRemoved = item.trackerRemoved
        needsSource = item.needsSource
    }
}

enum ThemeMode: String, CaseIterable, Identifiable, Sendable {
    case system, light, dark

    var id: String { rawValue }

    var title: String {
        switch self {
        case .system: String(localized: "System")
        case .light: String(localized: "Light")
        case .dark: String(localized: "Dark")
        }
    }
}

enum CoverTitleMode: String, CaseIterable, Identifiable, Sendable {
    case onCover, below, hidden

    var id: String { rawValue }

    var title: String {
        switch self {
        case .onCover: String(localized: "On cover")
        case .below: String(localized: "Below cover")
        case .hidden: String(localized: "Hidden")
        }
    }
}

enum CoverTap: String, CaseIterable, Identifiable, Sendable {
    case openDetails, resumeReading

    var id: String { rawValue }

    var title: String {
        switch self {
        case .openDetails: String(localized: "Open details")
        case .resumeReading: String(localized: "Resume reading")
        }
    }
}

/// The core's `AppSettings` as the UI edits it. Validation and clamping stay in the core.
struct Preferences: Equatable, Sendable {
    var theme: ThemeMode = .system
    var trueBlack = false
    /// Library grid columns on phones in portrait, 2–5.
    var gridColumnsPortrait = 3
    /// Library grid columns in landscape and on iPad, 2–10.
    var gridColumnsLandscape = 5
    var coverTitle: CoverTitleMode = .onCover
    var badgeUnread = true
    var badgeDownloaded = true
    var badgeTrackerStatus = false
    var badgeUpscaled = false
    /// nil = ask every time.
    var defaultFolderID: Int64?
    var showAllFolder = true
    var tapOnCover: CoverTap = .openDetails
    var resumeButton = true
    var refreshOngoingOnly = true
    var refreshWifiOnly = false
    var refreshOnAppOpen = false
    var refreshSkipUnstarted = false
    var notifyNewChapters = true
    var incognito = false
    /// Library shows a list (L2) instead of the cover grid (L1).
    var libraryListView = false
    /// Reader (T4), the same for every title. nil = automatic per title.
    var readerMode: ReadingMode?
    var pageLayout: PageLayout = .auto
    var readerBackground: ReaderBackground = .black
    var pageScaling: PageScaling = .fitScreen
    /// Taps on the sides turn the page unless this is off. "Halves" (Windows' default) counts as the
    /// sides here: with halves, touch has no spot left that brings the bars back.
    var tapZones: TapZones = .halves
    var invertTapZones = false
    var preloadPages = 4
    var stripGaps = false
    var keepScreenOn = true
    var hideBars = true
    var askMarkCompleted = true
    /// Pages are shown without their empty margins. Not in webtoons.
    var cropBorders = true
    /// 0xRRGGBB; nil = lime, which the app comes with.
    var accentColor: UInt32?

    static let `default` = Preferences()
    static let portraitColumnRange = 2...5
    static let landscapeColumnRange = 2...10

    init() {}

    init(theme: ThemeMode, trueBlack: Bool, gridColumnsPortrait: Int) {
        self.theme = theme
        self.trueBlack = trueBlack
        self.gridColumnsPortrait = gridColumnsPortrait
    }

    init(_ s: AppSettings) {
        theme = switch s.theme {
        case .system: .system
        case .light: .light
        case .dark: .dark
        }
        trueBlack = s.trueBlack
        gridColumnsPortrait = Int(s.gridColumnsPortrait)
        gridColumnsLandscape = Int(s.gridColumnsLandscape)
        coverTitle = switch s.coverTitle {
        case .onCover: .onCover
        case .below: .below
        case .hidden: .hidden
        }
        badgeUnread = s.badgeUnread
        badgeDownloaded = s.badgeDownloaded
        badgeTrackerStatus = s.badgeTrackerStatus
        badgeUpscaled = s.badgeUpscaled
        defaultFolderID = s.defaultFolderId
        showAllFolder = s.showAllFolder
        tapOnCover = switch s.tapOnCover {
        case .openDetails: .openDetails
        case .resumeReading: .resumeReading
        }
        resumeButton = s.resumeButton
        refreshOngoingOnly = s.refreshOngoingOnly
        refreshWifiOnly = s.refreshWifiOnly
        refreshOnAppOpen = s.refreshOnAppOpen
        refreshSkipUnstarted = s.refreshSkipUnstarted
        notifyNewChapters = s.notifyNewChapters
        incognito = s.incognito
        libraryListView = s.libraryListView
        readerMode = s.readerDefaultMode
        pageLayout = s.readerPageLayout
        readerBackground = s.readerBackground
        pageScaling = s.readerScaling
        tapZones = s.readerTapZones
        invertTapZones = s.readerInvertTapZones
        preloadPages = Int(s.readerPreloadPages)
        stripGaps = s.readerStripGaps
        keepScreenOn = s.readerKeepScreenOn
        hideBars = s.readerHideBars
        askMarkCompleted = s.readerAskMarkCompleted
        cropBorders = s.readerCropBorders
        accentColor = s.accentColor
    }

    /// Writes every modelled field onto settings read from the core.
    func apply(to s: inout AppSettings) {
        s.theme = switch theme {
        case .system: .system
        case .light: .light
        case .dark: .dark
        }
        s.trueBlack = trueBlack
        s.gridColumnsPortrait = UInt8(clamping: gridColumnsPortrait)
        s.gridColumnsLandscape = UInt8(clamping: gridColumnsLandscape)
        s.coverTitle = switch coverTitle {
        case .onCover: .onCover
        case .below: .below
        case .hidden: .hidden
        }
        s.badgeUnread = badgeUnread
        s.badgeDownloaded = badgeDownloaded
        s.badgeTrackerStatus = badgeTrackerStatus
        s.badgeUpscaled = badgeUpscaled
        s.defaultFolderId = defaultFolderID
        s.showAllFolder = showAllFolder
        s.tapOnCover = switch tapOnCover {
        case .openDetails: .openDetails
        case .resumeReading: .resumeReading
        }
        s.resumeButton = resumeButton
        s.refreshOngoingOnly = refreshOngoingOnly
        s.refreshWifiOnly = refreshWifiOnly
        s.refreshOnAppOpen = refreshOnAppOpen
        s.refreshSkipUnstarted = refreshSkipUnstarted
        s.notifyNewChapters = notifyNewChapters
        s.incognito = incognito
        s.libraryListView = libraryListView
        s.readerDefaultMode = readerMode
        s.readerPageLayout = pageLayout
        s.readerBackground = readerBackground
        s.readerScaling = pageScaling
        s.readerTapZones = tapZones
        s.readerInvertTapZones = invertTapZones
        s.readerPreloadPages = UInt8(clamping: preloadPages)
        s.readerStripGaps = stripGaps
        s.readerKeepScreenOn = keepScreenOn
        s.readerHideBars = hideBars
        s.readerAskMarkCompleted = askMarkCompleted
        s.readerCropBorders = cropBorders
        s.accentColor = accentColor
    }
}

/// A core error with a message fit for an alert.
struct CoreFailure: LocalizedError, Equatable, Sendable {
    enum Kind: Sendable {
        case database, folderNotFound, folderLocked, invalidName, duplicateName
        case network, source, sourceNotFound, sourceNotInstalled, invalidSourceList, duplicateSourceList
        case invalidPackage, titleNotFound
        /// The site wants a browser check (B6); `detail` is the address to open.
        case challenge
        /// It still says no after the check was passed.
        case refused
        /// `detail` is the tracker's or the core's own words.
        case tracker, trackerSignedOut
        /// A backup or one of the reader's own files; `detail` says why, for the user.
        case backup, file
        /// A comic server; `detail` says why, for the user. Or whose sign-in is missing: its address.
        case server, serverSignedOut
    }

    let kind: Kind
    let detail: String

    init(kind: Kind, detail: String = "") {
        self.kind = kind
        self.detail = detail
    }

    init(_ error: CoreError) {
        switch error {
        case .Database(let message): self.init(kind: .database, detail: message)
        case .FolderNotFound(let message): self.init(kind: .folderNotFound, detail: message)
        case .FolderLocked(let message): self.init(kind: .folderLocked, detail: message)
        case .InvalidName(let message): self.init(kind: .invalidName, detail: message)
        case .DuplicateName(let message): self.init(kind: .duplicateName, detail: message)
        case .Network(let message): self.init(kind: .network, detail: message)
        case .Source(let message): self.init(kind: .source, detail: message)
        case .SourceNotFound(let message): self.init(kind: .sourceNotFound, detail: message)
        case .SourceNotInstalled(let message): self.init(kind: .sourceNotInstalled, detail: message)
        case .InvalidSourceList(let message): self.init(kind: .invalidSourceList, detail: message)
        case .DuplicateSourceList(let message): self.init(kind: .duplicateSourceList, detail: message)
        case .InvalidPackage(let message): self.init(kind: .invalidPackage, detail: message)
        case .TitleNotFound(let message): self.init(kind: .titleNotFound, detail: message)
        case .Challenge(let message): self.init(kind: .challenge, detail: message)
        case .Tracker(let message): self.init(kind: .tracker, detail: message)
        case .TrackerSignedOut(let message): self.init(kind: .trackerSignedOut, detail: message)
        case .Backup(let message): self.init(kind: .backup, detail: message)
        case .File(let message): self.init(kind: .file, detail: message)
        case .Server(let message): self.init(kind: .server, detail: message)
        case .ServerSignedOut(let message): self.init(kind: .serverSignedOut, detail: message)
        }
    }

    var errorDescription: String? {
        switch kind {
        case .database: String(localized: "Something went wrong saving your changes.")
        case .folderNotFound: String(localized: "This folder no longer exists.")
        case .folderLocked: String(localized: "Tracker folders follow your tracker and can’t be changed.")
        case .invalidName: String(localized: "Folder names can’t be empty.")
        case .duplicateName: String(localized: "A folder with this name already exists.")
        case .network: String(localized: "Couldn’t reach the server. Check your connection and try again.")
        case .source: String(localized: "The source ran into a problem.")
        case .sourceNotFound: String(localized: "This source isn’t in any of your lists.")
        case .sourceNotInstalled: String(localized: "Install this source first.")
        case .invalidSourceList: String(localized: "That address isn’t a source list Comicly can read.")
        case .duplicateSourceList: String(localized: "That list is already added.")
        case .invalidPackage: String(localized: "That isn’t a source file Comicly can read.")
        case .titleNotFound: String(localized: "This title couldn’t be found.")
        case .challenge: String(localized: "\(ChallengeGate.host(of: detail)) asks for a quick browser check. Try again to open it.")
        case .refused: String(localized: "\(ChallengeGate.host(of: detail)) still turns Comicly away after the browser check, so this source can’t load right now.")
        case .tracker: Self.sentence(detail) ?? String(localized: "The tracker ran into a problem.")
        case .trackerSignedOut: Self.sentence(detail) ?? String(localized: "Sign in to your tracker again.")
        case .backup: Self.sentence(detail) ?? String(localized: "The backup couldn’t be read or written.")
        case .file: Self.sentence(detail) ?? String(localized: "This file couldn’t be read.")
        case .server: Self.sentence(detail) ?? String(localized: "The server ran into a problem.")
        case .serverSignedOut: String(localized: "Sign in to \(Servers.name(detail)) again in Browse.")
        }
    }

    /// The core writes its tracker errors as fragments with typewriter apostrophes.
    static func sentence(_ text: String) -> String? {
        let text = coreText(text.trimmingCharacters(in: .whitespacesAndNewlines)).replacingOccurrences(of: "'", with: "’")
        guard let first = text.first, let last = text.last else { return nil }
        return first.uppercased() + text.dropFirst() + (last.isLetter || last.isNumber || last == ")" ? "." : "")
    }
}
