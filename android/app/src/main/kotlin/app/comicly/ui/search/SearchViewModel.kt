package app.comicly.ui.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.MangaSummary
import app.comicly.core.SourceResults
import app.comicly.data.CoreGateway
import app.comicly.ui.browse.libraryIds
import app.comicly.ui.browse.marked
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class SearchScope { ALL, LIBRARY }

/** One source's answer; [loading] until it arrives. */
data class SearchSection(
    val sourceId: String,
    val name: String,
    val items: List<MangaSummary> = emptyList(),
    val error: UiText? = null,
    val loading: Boolean = true,
) {
    /** Answered with nothing: listed together in one line at the end. */
    val nothing: Boolean get() = !loading && error == null && items.isEmpty()
}

data class SearchUiState(
    val query: String = "",
    /** The query the results belong to. */
    val searched: String = "",
    val scope: SearchScope = SearchScope.ALL,
    /** Library titles whose name contains the query. */
    val library: List<MangaSummary> = emptyList(),
    /** Preferred source first, then the user's order. */
    val results: List<SearchSection> = emptyList(),
    val searching: Boolean = false,
    val noSources: Boolean = false,
    val error: UiText? = null,
)

/** A source's error comes back as text from the core; say it in the user's words. */
fun sourceError(error: String): UiText = UiText.res(
    when {
        // A browser check comes back as the challenged address.
        error.startsWith("http://") || error.startsWith("https://") -> R.string.search_source_check
        error.startsWith("network error") -> R.string.search_source_unreachable
        else -> R.string.error_source
    },
)

/** S1: the library, then global search across installed sources, streamed per source. */
class SearchViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(SearchUiState())
    val state: StateFlow<SearchUiState> = _state.asStateFlow()
    private var job: Job? = null

    /** Each search has its own number; a late answer of an older one is dropped. */
    @Volatile private var generation = 0

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.LibraryChanged) libraryChanged() }
        }
    }

    fun setQuery(query: String) {
        if (query.isNotEmpty()) {
            _state.update { it.copy(query = query) }
        } else {
            generation++
            job?.cancel()
            _state.update { SearchUiState(scope = it.scope) }
        }
    }

    fun setScope(scope: SearchScope) = _state.update { it.copy(scope = scope) }

    fun search() {
        val query = _state.value.query.trim()
        if (query.isEmpty()) return
        job?.cancel()
        val mine = ++generation
        fun change(to: (SearchUiState) -> SearchUiState) = _state.update { if (generation == mine) to(it) else it }
        change { it.copy(searched = query, library = emptyList(), results = emptyList(), searching = true, error = null, noSources = false) }
        job = viewModelScope.launch {
            try {
                val installed = core.installedSources()
                change { s ->
                    s.copy(results = installed.map { SearchSection(it.id, it.name) }, noSources = installed.isEmpty())
                }
                // Library matches are local and instant.
                val matches = libraryMatches(query)
                change { it.copy(library = matches) }
                if (installed.isNotEmpty()) {
                    val ids = libraryIds(core)
                    // Partial results arrive on worker threads; StateFlow.update is atomic.
                    val all = core.globalSearch(query) { partial -> change { it.answer(partial, ids) } }
                    change { state -> all.fold(state) { s, r -> s.answer(r, ids) } }
                }
                change { state ->
                    state.copy(
                        searching = false,
                        results = state.results.map { if (it.loading) it.copy(loading = false, error = UiText.res(R.string.search_source_unreachable)) else it },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                change { it.copy(searching = false, error = e.uiText(), results = emptyList()) }
            }
        }
    }

    private fun SearchUiState.answer(result: SourceResults, library: Map<Pair<String, String>, Long>): SearchUiState = copy(
        results = results.map { section ->
            if (section.sourceId != result.sourceId || !section.loading) {
                section
            } else {
                section.copy(
                    items = result.items.distinctBy { it.key }.map { it.marked(library) },
                    error = result.error?.let(::sourceError),
                    loading = false,
                )
            }
        },
    )

    private suspend fun libraryMatches(query: String): List<MangaSummary> = core.call {
        // Locale.ROOT, not the phone's language: in Turkish "i" and "I" are different letters.
        val wanted = query.lowercase(Locale.ROOT)
        library(null)
            .filter { it.name.lowercase(Locale.ROOT).contains(wanted) }
            .map { MangaSummary(it.sourceId, it.key, it.name, it.coverUrl, it.titleId) }
    }

    private fun libraryChanged() {
        val mine = generation
        val query = _state.value.searched
        if (query.isEmpty()) return
        viewModelScope.launch {
            val matches = runCatching { libraryMatches(query) }.getOrNull() ?: return@launch
            val ids = runCatching { libraryIds(core) }.getOrNull() ?: return@launch
            _state.update { state ->
                if (generation != mine) return@update state
                state.copy(library = matches, results = state.results.map { s -> s.copy(items = s.items.map { it.marked(ids) }) })
            }
        }
    }
}
