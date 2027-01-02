import Foundation
import Observation

/// One source's page: listings (Popular, Latest, …), search with filters, and paging.
@MainActor
@Observable
final class SourceModel {
    let source: SourceInfo

    private(set) var listings: [Listing] = []
    private(set) var filters: [Filter] = []
    /// nil = search mode (query + filters).
    private(set) var selectedListingID: String?
    private(set) var query = ""
    /// Filter values the user set, keyed by filter id.
    private(set) var filterValues: [String: FilterValue] = [:]

    private(set) var items: [MangaSummary] = []
    private(set) var hasNext = false
    private(set) var errorMessage: String?
    private(set) var didStart = false

    /// Generation whose page is loading; a reload while a page is in flight starts its own load.
    private var loadingGeneration: Int?
    var isLoading: Bool { loadingGeneration == generation }

    private var page = 0
    /// Ignores pages from a superseded request (listing or query changed meanwhile).
    private var generation = 0
    private let client: CoreClient?

    init(source: SourceInfo, client: CoreClient?) {
        self.source = source
        self.client = client
    }

    var isSearching: Bool { selectedListingID == nil }
    var activeFilterCount: Int { filterValues.count }

    /// `query`: a search to begin with instead of the first listing.
    func start(query: String? = nil) async {
        guard !didStart, let client else { return }
        didStart = true
        do {
            listings = try await client.listings(sourceID: source.id)
        } catch {
            errorMessage = error.localizedDescription
        }
        filters = (try? await client.filters(sourceID: source.id)) ?? []
        if let query {
            self.query = query
        } else {
            selectedListingID = listings.first?.id
        }
        await reload()
    }

    func select(listingID: String) async {
        guard listingID != selectedListingID else { return }
        selectedListingID = listingID
        await reload()
    }

    /// Searches with the current filters. An empty query with no filters goes back to the first listing.
    func search(_ text: String) async {
        query = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if query.isEmpty && filterValues.isEmpty, let first = listings.first {
            selectedListingID = first.id
        } else {
            selectedListingID = nil
        }
        await reload()
    }

    func apply(filters values: [String: FilterValue]) async {
        filterValues = values
        await search(query)
    }

    func reload() async {
        generation += 1
        page = 0
        items = []
        hasNext = true
        errorMessage = nil
        await loadMore()
    }

    func loadMore() async {
        guard let client, hasNext, loadingGeneration != generation else { return }
        let generation = self.generation
        let nextPage = page + 1
        loadingGeneration = generation
        defer { if loadingGeneration == generation { loadingGeneration = nil } }
        do {
            let result = try await client.browse(
                sourceID: source.id,
                listingID: selectedListingID,
                query: isSearching && !query.isEmpty ? query : nil,
                filters: isSearching ? Array(filterValues.values) : [],
                page: nextPage
            )
            guard generation == self.generation else { return }
            let known = Set(items.map(\.id))
            items += result.items.filter { !known.contains($0.id) }
            hasNext = result.hasNext && !result.items.isEmpty
            page = nextPage
        } catch {
            guard generation == self.generation else { return }
            errorMessage = error.localizedDescription
            hasNext = false
        }
    }
}
