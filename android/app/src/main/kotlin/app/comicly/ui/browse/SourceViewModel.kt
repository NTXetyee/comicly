package app.comicly.ui.browse

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.Filter
import app.comicly.core.FilterKind
import app.comicly.core.FilterValue
import app.comicly.core.Listing
import app.comicly.core.MangaSummary
import app.comicly.data.CoreGateway
import app.comicly.data.userMessageRes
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
    /** Filter values by filter id. Absent = the source's default. */
    val values: Map<String, FilterValue> = emptyMap(),
    val items: List<MangaSummary> = emptyList(),
    val page: Int = 0,
    val hasNext: Boolean = false,
    val loading: Boolean = true,
    @StringRes val error: Int? = null,
) {
    val searching: Boolean get() = listingId == null
    val activeFilterCount: Int get() = values.size
}

/** B2–B4: a source's listings, search and filters, paged 20 at a time by the core. */
class SourceViewModel(private val core: CoreGateway, private val sourceId: String) : ViewModel() {
    private val _state = MutableStateFlow(SourceUiState())
    val state: StateFlow<SourceUiState> = _state.asStateFlow()
    private var loadJob: Job? = null

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.LIBRARY_CHANGED) refreshInLibrary() }
        }
        viewModelScope.launch {
            val name = runCatching { core.installedSources().firstOrNull { it.id == sourceId }?.name }.getOrNull() ?: sourceId
            val listings = runCatching { core.sourceListings(sourceId) }.getOrDefault(emptyList())
            val filters = runCatching { core.sourceFilters(sourceId) }.getOrDefault(emptyList())
            _state.update { it.copy(name = name, listings = listings, filters = filters, listingId = listings.firstOrNull()?.id) }
            reload()
        }
    }

    fun selectListing(id: String) {
        _state.update { it.copy(listingId = id) }
        reload()
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    /** Runs a search with the current query and filters. */
    fun search() {
        _state.update { it.copy(listingId = null) }
        reload()
    }

    fun setFilter(value: FilterValue) = _state.update { it.copy(values = it.values + (value.filterId() to value)) }
    fun clearFilter(id: String) = _state.update { it.copy(values = it.values - id) }
    fun resetFilters() = _state.update { it.copy(values = emptyMap()) }

    fun retry() = reload()

    fun loadMore() {
        val s = _state.value
        if (s.loading || !s.hasNext) return
        load(s.page + 1)
    }

    private fun reload() {
        _state.update { it.copy(items = emptyList(), page = 0, hasNext = false, error = null) }
        load(1)
    }

    private fun load(page: Int) {
        loadJob?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loadJob = viewModelScope.launch {
            val s = _state.value
            runCatching {
                core.browse(sourceId, s.listingId, s.query.takeIf { s.searching && it.isNotBlank() }, s.values.values.toList(), page)
            }.onSuccess { result ->
                _state.update {
                    it.copy(
                        items = if (page == 1) result.items else it.items + result.items.filterNot { n -> it.items.any { o -> o.key == n.key } },
                        page = page,
                        hasNext = result.hasNext,
                        loading = false,
                    )
                }
            }.onFailure { e -> _state.update { it.copy(loading = false, error = e.userMessageRes()) } }
        }
    }

    /** Library membership changed elsewhere: reload the pages we have so "In library" badges update. */
    private fun refreshInLibrary() {
        val s = _state.value
        if (s.page == 0 || s.loading) return
        viewModelScope.launch {
            val fresh = (1..s.page).flatMap { p ->
                runCatching { core.browse(sourceId, s.listingId, s.query.takeIf { s.searching && it.isNotBlank() }, s.values.values.toList(), p).items }
                    .getOrDefault(emptyList())
            }
            if (fresh.isNotEmpty()) _state.update { it.copy(items = fresh.distinctBy { m -> m.key }) }
        }
    }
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
