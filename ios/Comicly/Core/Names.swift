import Foundation

/// What is counted. Each language has its own way with numbers, so both forms are texts of their own.
enum Counted { case title, chapter, newChapter, download, source, change }

/// "1 title", "12 titles".
func counted(_ count: Int, _ what: Counted) -> String {
    let n = count.formatted()
    return switch what {
    case .title: plural(count, String(localized: "1 title"), String(localized: "\(n) titles"))
    case .chapter: plural(count, String(localized: "1 chapter"), String(localized: "\(n) chapters"))
    case .newChapter: plural(count, String(localized: "1 new chapter"), String(localized: "\(n) new chapters"))
    case .download: plural(count, String(localized: "1 download"), String(localized: "\(n) downloads"))
    case .source: plural(count, String(localized: "1 source"), String(localized: "\(n) sources"))
    case .change: plural(count, String(localized: "1 change"), String(localized: "\(n) changes"))
    }
}

/// The text for one, or the one for any other number.
func plural(_ count: some BinaryInteger, _ one: String, _ many: String) -> String { count == 1 ? one : many }

/// "2027-01-02", the day it is here, for file names.
func fileDay(_ date: Date = Date()) -> String {
    let parts = Calendar(identifier: .gregorian).dateComponents([.year, .month, .day], from: date)
    return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
}

extension Chapter {
    /// "Vol. 3 Chapter 98.5 · The Third Gate", with the parts the source gives.
    var displayName: String {
        var parts: [String] = []
        if let volume { parts.append(String(localized: "Vol. \(Self.format(volume))")) }
        if let number { parts.append(String(localized: "Chapter \(Self.format(number))")) }
        let head = parts.joined(separator: " ")
        let name = title.flatMap { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0 }
        switch (head.isEmpty, name) {
        case (true, let name): return name ?? String(localized: "Untitled chapter")
        case (false, nil): return head
        case (false, let name?): return "\(head) · \(name)"
        }
    }

    /// "Ch. 98", for places too small for the whole name.
    var shortName: String { number.map { String(localized: "Ch. \(Self.format($0))") } ?? displayName }

    /// Up to two decimals: 98, 98.5, 10.25.
    static func format(_ value: Float) -> String {
        Double(value).formatted(.number.precision(.fractionLength(0...2)).grouping(.never))
    }
}

extension Tracker {
    /// The tracker's own name (a brand: not translated).
    var displayName: String {
        switch self {
        case .aniList: "AniList"
        case .myAnimeList: "MyAnimeList"
        case .kitsu: "Kitsu"
        case .mangaUpdates: "MangaUpdates"
        case .mangaDex: "MangaDex"
        case .mangaBaka: "MangaBaka"
        }
    }
}

extension ReadingMode {
    var isPaged: Bool { self == .leftToRight || self == .rightToLeft }

    var label: String {
        switch self {
        case .rightToLeft: String(localized: "Right to left")
        case .leftToRight: String(localized: "Left to right")
        case .vertical: String(localized: "Vertical")
        case .webtoon: String(localized: "Long strip")
        }
    }
}

/// Bytes as people read them: "412 MB".
func byteText(_ bytes: UInt64) -> String {
    let units = ["bytes", "KB", "MB", "GB", "TB"]
    var value = Double(bytes), unit = 0
    while value >= 1000, unit < units.count - 1 { value /= 1000; unit += 1 }
    let digits = unit < 2 || value >= 100 ? 0 : 1
    return "\(value.formatted(.number.precision(.fractionLength(0...digits)))) \(units[unit])"
}
