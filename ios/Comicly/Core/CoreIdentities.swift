import Foundation

/// A title to open, from wherever it was listed (browse, search, library, history).
struct TitleRef: Hashable, Sendable {
    let sourceID: String
    let key: String
    /// Shown while the details load.
    var title: String
    var coverURL: String?
}

extension SourceInfo: @retroactive Identifiable {}

extension MangaSummary: @retroactive Identifiable {
    public var id: String { "\(sourceId)\u{1F}\(key)" }

    var ref: TitleRef { TitleRef(sourceID: sourceId, key: key, title: title, coverURL: coverUrl) }
}

extension SourceResults: @retroactive Identifiable {
    public var id: String { sourceId }
}

extension SourceList: @retroactive Identifiable {
    public var id: String { url }
}

extension HistoryEntry: @retroactive Identifiable {}

extension LibraryEntry {
    var isOwnFile: Bool { sourceID == ownFilesID }
    /// Its chapters can be downloaded, and it can move to another source.
    var hasSource: Bool { !needsSource && !isOwnFile }
    var ref: TitleRef { TitleRef(sourceID: sourceID, key: key, title: name, coverURL: coverURL) }
}

extension HistoryEntry {
    var ref: TitleRef { TitleRef(sourceID: sourceId, key: key, title: title, coverURL: coverUrl) }
}

extension Array {
    /// The array after a list's drag: the elements at `source` in front of the one at `destination`.
    func moving(_ source: IndexSet, to destination: Int) -> [Element] {
        let moved = source.map { self[$0] }
        let before = indices.filter { $0 < destination && !source.contains($0) }.map { self[$0] }
        let after = indices.filter { $0 >= destination && !source.contains($0) }.map { self[$0] }
        return before + moved + after
    }
}
