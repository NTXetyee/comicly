import Foundation
import Observation

/// Title page: details + chapters in one source call, library membership and folders.
@MainActor
@Observable
final class TitleModel {
    enum State {
        case loading
        case loaded(MangaDetails, [Chapter])
        case failed(String)
    }

    let ref: TitleRef
    private(set) var state: State = .loading
    /// Library id when the title is in the library.
    private(set) var libraryID: Int64?
    /// Folders the title is in (when in the library).
    private(set) var folderIDs: [Int64] = []
    private(set) var isWorking = false
    var errorMessage: String?

    private let client: CoreClient?

    init(ref: TitleRef, client: CoreClient?) {
        self.ref = ref
        self.client = client
    }

    var details: MangaDetails? {
        if case .loaded(let details, _) = state { return details }
        return nil
    }

    var chapters: [Chapter] {
        if case .loaded(_, let chapters) = state { return chapters }
        return []
    }

    var isInLibrary: Bool { libraryID != nil }

    /// Loads details and chapters, then records the visit in History (the core skips it in incognito).
    func load() async {
        guard let client else { return }
        do {
            let result = try await client.title(sourceID: ref.sourceID, key: ref.key)
            state = .loaded(result.details, result.chapters)
            libraryID = result.details.inLibrary
            if let libraryID { folderIDs = (try? await client.titleFolders(titleID: libraryID)) ?? [] }
            try? await client.recordOpened(sourceID: ref.sourceID, key: ref.key)
        } catch {
            if case .loading = state { state = .failed(error.localizedDescription) } else { errorMessage = error.localizedDescription }
        }
    }

    /// Adds the title with the chosen folders (may be empty: All only).
    func add(folderIDs: [Int64]) async {
        guard let client else { return }
        isWorking = true
        defer { isWorking = false }
        do {
            libraryID = try await client.addToLibrary(sourceID: ref.sourceID, key: ref.key, folderIDs: folderIDs)
            self.folderIDs = folderIDs
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func setFolders(_ ids: [Int64]) async {
        guard let client, let libraryID else { return }
        do {
            try await client.setTitleFolders(titleID: libraryID, folderIDs: ids)
            folderIDs = ids
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    func remove() async {
        guard let client, let libraryID else { return }
        do {
            try await client.removeFromLibrary(titleID: libraryID)
            self.libraryID = nil
            folderIDs = []
        } catch {
            errorMessage = error.localizedDescription
        }
    }

    /// "Ch. 12 · The Long Road", "Vol. 2 Ch. 3", or the chapter's own title.
    static func label(for chapter: Chapter) -> String {
        var parts: [String] = []
        if let volume = chapter.volume { parts.append(String(localized: "Vol. \(volume.formatted())")) }
        if let number = chapter.chapter { parts.append(String(localized: "Ch. \(number.formatted())")) }
        let numbers = parts.joined(separator: " ")
        switch (numbers.isEmpty, chapter.title?.isEmpty == false ? chapter.title : nil) {
        case (true, let title?): return title
        case (false, let title?): return "\(numbers) · \(title)"
        case (false, nil): return numbers
        case (true, nil): return String(localized: "Chapter")
        }
    }

    /// Folder ids after toggling `id`: a title is in at most one tracker folder.
    static func toggling(_ id: Int64, in selection: [Int64], folders: [FolderItem]) -> [Int64] {
        if selection.contains(id) { return selection.filter { $0 != id } }
        guard let folder = folders.first(where: { $0.id == id }) else { return selection }
        var next = selection
        if folder.isTrackerFolder {
            let trackerIDs = Set(folders.filter(\.isTrackerFolder).map(\.id))
            next.removeAll { trackerIDs.contains($0) }
        }
        next.append(id)
        return next
    }
}
