import Foundation
import Observation

/// One source's answer; `isLoading` until it arrives.
struct SearchSection: Identifiable, Equatable, Sendable {
    let source: SourceInfo
    var items: [MangaSummary] = []
    var error: String?
    var isLoading = true

    var id: String { source.id }
    /// Answered with nothing: listed together in one line at the end.
    var isEmpty: Bool { !isLoading && error == nil && items.isEmpty }
}

enum SearchScope: String, CaseIterable, Identifiable, Sendable {
    case all, library
    var id: String { rawValue }
    var label: String { self == .all ? String(localized: "All") : String(localized: "Library") }
}

/// S1: the library, then every installed source at once. Results stream in per source; rows keep the
/// installed order (preferred first). A new query ignores late results from the previous one.
@MainActor
@Observable
final class SearchModel {
    /// The query the results belong to.
    private(set) var query = ""
    /// Library titles whose name contains the query.
    private(set) var library: [LibraryEntry] = []
    private(set) var sections: [SearchSection] = []
    private(set) var isSearching = false
    private(set) var hasSources = true
    private(set) var errorMessage: String?
    var scope = SearchScope.all

    @ObservationIgnored private var generation = 0
    @ObservationIgnored private let client: CoreClient?
    @ObservationIgnored private var follower: Follower?

    init(client: CoreClient?) {
        self.client = client
        follower = Follower(client) { [weak self] event in if event == .libraryChanged { await self?.libraryChanged() } }
    }

    func search(_ text: String) async {
        let query = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let client, !query.isEmpty else { return }
        generation += 1
        let generation = self.generation
        self.query = query
        (library, sections, errorMessage) = ([], [], nil)
        isSearching = true
        do {
            let installed = try await client.installedSources()
            // Library matches are local and instant.
            let all = try await client.library(folderID: nil)
            guard generation == self.generation else { return }
            library = Self.matches(query, in: all)
            hasSources = !installed.isEmpty
            sections = installed.map { SearchSection(source: $0) }
            if !installed.isEmpty {
                for await result in client.globalSearch(query) {
                    guard generation == self.generation else { return }
                    guard let index = sections.firstIndex(where: { $0.id == result.sourceId }) else { continue }
                    sections[index].items = result.items.uniqued(by: \.key)
                    sections[index].error = result.error.map(Self.words)
                    sections[index].isLoading = false
                }
            }
        } catch {
            if generation == self.generation { errorMessage = error.localizedDescription }
        }
        guard generation == self.generation else { return }
        for index in sections.indices where sections[index].isLoading {
            sections[index].isLoading = false
            sections[index].error = String(localized: "Couldn’t reach this source.")
        }
        isSearching = false
    }

    func clear() {
        generation += 1
        (query, library, sections, errorMessage, isSearching) = ("", [], [], nil, false)
    }

    private func libraryChanged() async {
        let generation = self.generation
        guard !query.isEmpty, let all = try? await client?.library(folderID: nil), generation == self.generation else { return }
        library = Self.matches(query, in: all)
        let ids = Dictionary(all.map { (TitleKey(sourceID: $0.sourceID, key: $0.key), $0.id) }) { $1 }
        for section in sections.indices {
            for item in sections[section].items.indices {
                let result = sections[section].items[item]
                sections[section].items[item].inLibrary = ids[TitleKey(sourceID: result.sourceId, key: result.key)]
            }
        }
    }

    /// Lowercased without the device's language: in Turkish "i" and "I" are different letters.
    static func matches(_ query: String, in library: [LibraryEntry]) -> [LibraryEntry] {
        let wanted = query.lowercased()
        return library.filter { $0.name.lowercased().contains(wanted) }
    }

    /// A source's error comes back as text from the core; say it in the user's words.
    static func words(_ error: String) -> String {
        // A browser check comes back as the challenged address.
        if error.hasPrefix("http://") || error.hasPrefix("https://") { return String(localized: "Asks for a quick browser check. Open this source to do it.") }
        if error.hasPrefix("network error") { return String(localized: "Couldn’t reach this source.") }
        return String(localized: "The source ran into a problem.")
    }
}
