import Foundation

enum LibrarySort: String, CaseIterable, Identifiable, Codable, Sendable {
    case lastRead, title, unreadCount

    var id: String { rawValue }

    var label: String {
        switch self {
        case .lastRead: String(localized: "Last read")
        case .title: String(localized: "Title")
        case .unreadCount: String(localized: "Unread count")
        }
    }
}

/// L3 sort and filter. The core's `library()` has neither and `AppSettings` has no field for them, so the
/// app sorts and filters the list itself and keeps the choice on the device, as Windows and Android do
/// (STUB, CORE_REQUESTS #19).
struct LibraryViewOptions: Codable, Equatable, Sendable {
    var sort = LibrarySort.lastRead
    var reversed = false
    var onlyUnread = false
    var onlyDownloaded = false

    var filterCount: Int { (onlyUnread ? 1 : 0) + (onlyDownloaded ? 1 : 0) }

    /// `readRank`: position of each title id in history, 0 = read most recently.
    func apply(to items: [LibraryEntry], readRank: [Int64: Int]) -> [LibraryEntry] {
        let shown = items.filter { (!onlyUnread || $0.unreadCount > 0) && (!onlyDownloaded || $0.downloadedCount > 0) }
        func byName(_ a: LibraryEntry, _ b: LibraryEntry) -> Bool { a.name.localizedStandardCompare(b.name) == .orderedAscending }
        let sorted = shown.sorted { a, b in
            switch sort {
            case .title:
                return byName(a, b)
            case .lastRead:
                // Read most recently first; never read last, by name.
                let (x, y) = (readRank[a.id] ?? .max, readRank[b.id] ?? .max)
                return x == y ? byName(a, b) : x < y
            case .unreadCount:
                return a.unreadCount == b.unreadCount ? byName(a, b) : a.unreadCount > b.unreadCount
            }
        }
        return reversed ? sorted.reversed() : sorted
    }

    private static let key = "library.view"

    static func stored(in defaults: UserDefaults = .standard) -> LibraryViewOptions {
        defaults.data(forKey: key).flatMap { try? JSONDecoder().decode(LibraryViewOptions.self, from: $0) } ?? LibraryViewOptions()
    }

    func store(in defaults: UserDefaults = .standard) { defaults.set(try? JSONEncoder().encode(self), forKey: Self.key) }
}
