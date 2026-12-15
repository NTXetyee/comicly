package app.comicly.ui.search

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.SourceResults
import app.comicly.data.CoreGateway
import app.comicly.data.userMessageRes
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SearchUiState(
    val query: String = "",
    /** The query the results belong to. */
    val searched: String = "",
    /** Preferred source first, then the user's order; rows appear as each source answers. */
    val results: List<SourceResults> = emptyList(),
    val searching: Boolean = false,
    val noSources: Boolean = false,
    @StringRes val error: Int? = null,
)

/** S1: global search across installed sources, streamed per source. */
class SearchViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null
    private var order: List<String> = emptyList()

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    fun search() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        job?.cancel()
        _state.update { it.copy(searched = query, results = emptyList(), searching = true, error = null, noSources = false) }
        job = viewModelScope.launch {
            order = runCatching { core.installedSources().map { it.id } }.getOrDefault(emptyList())
            if (order.isEmpty()) {
                _state.update { it.copy(searching = false, noSources = true) }
                return@launch
            }
            runCatching {
                core.globalSearch(query) { partial ->
                    // Worker threads: StateFlow.update is atomic.
                    _state.update { s -> if (s.searched != query) s else s.copy(results = merge(s.results, partial)) }
                }
            }.onSuccess { all ->
                _state.update { s -> if (s.searched != query) s else s.copy(results = all, searching = false) }
            }.onFailure { e ->
                _state.update { s -> if (s.searched != query) s else s.copy(searching = false, error = e.userMessageRes()) }
            }
        }
    }

    private fun merge(current: List<SourceResults>, partial: SourceResults): List<SourceResults> =
        (current.filterNot { it.sourceId == partial.sourceId } + partial)
            .sortedBy { order.indexOf(it.sourceId).let { i -> if (i < 0) Int.MAX_VALUE else i } }
}
