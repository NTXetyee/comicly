import ComiclyCore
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
            name: folder.name,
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
    let coverURL: URL?
    let sourceID: String
    let unreadCount: Int
    let downloadedCount: Int

    init(_ item: LibraryItem) {
        id = item.titleId
        name = item.name
        coverURL = item.coverUrl.flatMap(URL.init(string:))
        sourceID = item.sourceId
        unreadCount = Int(item.unreadCount)
        downloadedCount = Int(item.downloadedCount)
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

/// Appearance part of the core's `AppSettings`.
struct AppearanceSettings: Equatable, Sendable {
    var theme: ThemeMode
    var trueBlack: Bool
    /// Library grid columns on phones in portrait, 2–5.
    var gridColumnsPortrait: Int

    static let `default` = AppearanceSettings(theme: .system, trueBlack: false, gridColumnsPortrait: 3)
    static let gridColumnRange = 2...5

    init(theme: ThemeMode, trueBlack: Bool, gridColumnsPortrait: Int) {
        self.theme = theme
        self.trueBlack = trueBlack
        self.gridColumnsPortrait = gridColumnsPortrait
    }

    init(_ settings: AppSettings) {
        let theme: ThemeMode = switch settings.theme {
        case .system: .system
        case .light: .light
        case .dark: .dark
        }
        self.init(theme: theme, trueBlack: settings.trueBlack, gridColumnsPortrait: Int(settings.gridColumnsPortrait))
    }

    var coreSettings: AppSettings {
        let theme: Theme = switch self.theme {
        case .system: .system
        case .light: .light
        case .dark: .dark
        }
        let columns = min(max(gridColumnsPortrait, Self.gridColumnRange.lowerBound), Self.gridColumnRange.upperBound)
        return AppSettings(theme: theme, trueBlack: trueBlack, gridColumnsPortrait: UInt8(columns))
    }
}

enum CoreChange: Sendable, Equatable {
    case folders, library, settings

    init(_ event: CoreEvent) {
        switch event {
        case .foldersChanged: self = .folders
        case .libraryChanged: self = .library
        case .settingsChanged: self = .settings
        }
    }
}

/// A core error with a message fit for an alert.
struct CoreFailure: LocalizedError, Equatable, Sendable {
    enum Kind: Sendable { case database, folderNotFound, folderLocked, invalidName, duplicateName }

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
        }
    }

    var errorDescription: String? {
        switch kind {
        case .database: String(localized: "Comicly couldn’t save that change. (\(detail))")
        case .folderNotFound: String(localized: "That folder no longer exists.")
        case .folderLocked: String(localized: "Tracker folders follow your tracker’s statuses and can’t be renamed or deleted.")
        case .invalidName: String(localized: "Folder names can’t be empty.")
        case .duplicateName: String(localized: "A folder with this name already exists.")
        }
    }
}
