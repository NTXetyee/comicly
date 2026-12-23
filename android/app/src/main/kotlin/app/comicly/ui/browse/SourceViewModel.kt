package app.comicly.ui.browse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.Filter
import app.comicly.core.FilterKind
import app.comicly.core.FilterValue
import app.comicly.core.Listing
import app.comicly.core.MangaSummary
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SourceUiState(
    val name: String = "",
    val listings: List<Listing> = emptyList(),
    val filters: List<Filter> = emptyList(),
    /** Selected listing; null = search mode (query + filters). */
    val listingId: String? = null,
    val query: String = "",
    /**
     * Filter values by filter id, only those the user changed: some sources can't take their own
     * defaults back (W12).
     */
    val values: Map<String, FilterValue> = emptyMap(),
    val items: List<MangaSummary> = emptyList(),
    val page: Int = 0,
    val hasNext: Boolean = false,
    val loading: Boolean = true,
    /** Failed first page (no items) or failed next page. */
    val error: UiText? = null,
    /** Counts new listings and searches, so the grid starts at the top for each. */
    val request: Int = 0,
) {
    val searching: Boolean get() = listingId == null
    val activeFilterCount: Int get() = values.size
}

/** B2–B4: a source's listings, search and filters, paged by the source. */
class SourceViewModel(
    private val core: CoreGateway,
    private val sourceId: String,
    initialQuery: String = "",
) : ViewModel() {
    private val _state = MutableStateFlow(SourceUiState(query = initialQuery))
    val state: StateFlow<SourceUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    /** Name, listings and filters are there; until then a retry starts over. */
    private var ready = false

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.LibraryChanged) markInLibrary() }
        }
        start()
    }

    private fun start() {
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            try {
                val name = core.installedSources().firstOrNull { it.id == sourceId }?.name ?: sourceId
                _state.update { it.copy(name = name) }
                val listings = core.sourceListings(sourceId)
                val filters = core.sourceFilters(sourceId)
                ready = true
                _state.update {
                    it.copy(
                        listings = listings,
                        filters = filters,
                        listingId = if (it.query.isBlank()) listings.firstOrNull()?.id else null,
                    )
                }
                reload()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.uiText()) }
            }
        }
    }

    fun selectListing(id: String) {
        _state.update { it.copy(listingId = id, query = "") }
        reload()
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    /** Runs a search with the current query and filters. */
    fun search() {
        if (!ready) return
        _state.update { it.copy(listingId = null) }
        reload()
    }

    fun setFilter(value: FilterValue) = _state.update { state ->
        val id = value.filterId()
        val isDefault = state.filters.firstOrNull { it.id == id }?.defaultValue() == value
        state.copy(values = if (isDefault) state.values - id else state.values + (id to value))
    }

    fun clearFilter(id: String) = _state.update { it.copy(values = it.values - id) }
    fun resetFilters() = _state.update { it.copy(values = emptyMap()) }

    fun retry() {
        val s = _state.value
        when {
            !ready -> start()
            s.items.isEmpty() -> reload()
            else -> load(s.page + 1)
        }
    }

    /** The next page; after a failed one only the retry button asks again. */
    fun loadMore() {
        val s = _state.value
        if (s.loading || !s.hasNext || s.error != null) return
        load(s.page + 1)
    }

    private fun reload() {
        _state.update { it.copy(items = emptyList(), page = 0, hasNext = false, request = it.request + 1) }
        load(1)
    }

    private fun load(page: Int) {
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            val s = _state.value
            try {
                val result = core.browse(
                    sourceId,
                    s.listingId,
                    s.query.takeIf { s.searching && it.isNotBlank() },
                    if (s.searching) s.values.values.toList() else emptyList(),
                    page,
                )
                _state.update {
                    val before = if (page == 1) emptyList() else it.items
                    val seen = before.mapTo(HashSet()) { m -> m.key }
                    it.copy(
                        items = before + result.items.filter { m -> seen.add(m.key) },
                        page = page,
                        hasNext = result.hasNext,
                        loading = false,
                    )
                }
                // The library may have changed while the page was on its way.
                markInLibrary()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = e.uiText()) }
            }
        }
    }

    /** Refreshes the "In library" marks from the library itself, without asking the source again. */
    private fun markInLibrary() {
        viewModelScope.launch {
            val ids = runCatching { libraryIds(core) }.getOrNull() ?: return@launch
            _state.update { state -> state.copy(items = state.items.map { it.marked(ids) }) }
        }
    }
}

/** Library title ids by (source, key). */
suspend fun libraryIds(core: CoreGateway): Map<Pair<String, String>, Long> =
    core.call { library(null).associate { (it.sourceId to it.key) to it.titleId } }

fun MangaSummary.marked(library: Map<Pair<String, String>, Long>): MangaSummary {
    val id = library[sourceId to key]
    return if (id == inLibrary) this else copy(inLibrary = id)
}

fun FilterValue.filterId(): String = when (this) {
    is FilterValue.Text -> id
    is FilterValue.Sort -> id
    is FilterValue.Check -> id
    is FilterValue.Select -> id
    is FilterValue.MultiSelect -> id
    is FilterValue.Range -> id
}

/** The value the source assumes when the user hasn't touched a filter. */
fun Filter.defaultValue(): FilterValue? = when (val k = kind) {
    is FilterKind.Sort -> FilterValue.Sort(id, k.defaultIndex ?: 0, k.defaultAscending)
    is FilterKind.Check -> k.defaultValue?.let { FilterValue.Check(id, if (it) 1 else 0) }
    is FilterKind.Select -> k.defaultValue?.let { FilterValue.Select(id, it) }
    is FilterKind.MultiSelect ->
        if (k.defaultIncluded.isEmpty() && k.defaultExcluded.isEmpty()) null else FilterValue.MultiSelect(id, k.defaultIncluded, k.defaultExcluded)
    else -> null
}

/** Select/MultiSelect values are the option's id, or its text when the source gives no ids. */
fun optionValue(ids: List<String>?, options: List<String>, index: Int): String = ids?.getOrNull(index) ?: options[index]
