package app.comicly.ui.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.LibraryItem
import app.comicly.core.TrackedTitle
import app.comicly.core.Tracker
import app.comicly.tracking.Tracking
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A source title a tracker entry can be linked to. */
data class LinkCandidate(val sourceId: String, val key: String, val title: String, val coverUrl: String?, val sourceName: String) {
    val id: String get() = "$sourceId/$key"
}

/** The search for the title to read a tracker entry from. */
data class LinkSearch(
    val entry: TrackedTitle,
    val query: String,
    val results: List<LinkCandidate> = emptyList(),
    val searching: Boolean = false,
    val selected: String? = null,
    val linking: Boolean = false,
    val error: UiText? = null,
) {
    val pick: LinkCandidate? get() = results.firstOrNull { it.id == selected }
}

data class LinkTitlesState(
    val loading: Boolean = true,
    val tracker: Tracker = Tracker.ANI_LIST,
    val signedIn: Boolean = false,
    val unlinked: List<TrackedTitle> = emptyList(),
    val linked: List<TrackedTitle> = emptyList(),
    val removed: List<TrackedTitle> = emptyList(),
    /** Library titles the tracker list doesn't have. */
    val untracked: List<LibraryItem> = emptyList(),
    val link: LinkSearch? = null,
    val message: UiText? = null,
)

/** Tracker titles without a source, entries removed on the tracker, and library titles without an entry. */
class LinkTitlesViewModel(private val tracking: Tracking) : ViewModel() {
    private val calls = tracking.calls
    private val _state = MutableStateFlow(LinkTitlesState())
    val state: StateFlow<LinkTitlesState> = _state.asStateFlow()
    private var loading: Job? = null
    private var searching: Job? = null

    /** Which search is the current one; also read on the core's thread. */
    @Volatile private var generation = 0

    init {
        viewModelScope.launch {
            // The automatic search changes the list title by title: at most a few reloads a second.
            tracking.core.events
                .filter { it == CoreEvent.TrackersChanged || it == CoreEvent.LibraryChanged }
                .conflate()
                .collect {
                    load().join()
                    delay(RELOAD_GAP_MS)
                }
        }
    }

    fun load(): Job {
        loading?.cancel()
        return viewModelScope.launch {
            attempt {
                val tracker = calls.preferred()
                val signedIn = calls.account(tracker) != null
                val titles = if (signedIn) calls.titles(tracker) else emptyList()
                val untracked = if (signedIn) {
                    tracking.core.library(null).filter { !it.tracked && !it.trackerRemoved }
                } else {
                    emptyList()
                }
                _state.update {
                    it.copy(
                        loading = false,
                        tracker = tracker,
                        signedIn = signedIn,
                        unlinked = titles.filter { t -> !t.removed && t.titleId == null },
                        linked = titles.filter { t -> !t.removed && t.titleId != null },
                        removed = titles.filter { t -> t.removed },
                        untracked = untracked,
                    )
                }
            }
        }.also { loading = it }
    }

    fun openLink(entry: TrackedTitle) {
        _state.update { it.copy(link = LinkSearch(entry, entry.title)) }
        search()
    }

    fun closeLink() {
        generation++
        searching?.cancel()
        _state.update { it.copy(link = null) }
    }

    fun setQuery(query: String) = updateLink { it.copy(query = query) }

    fun select(id: String) = updateLink { it.copy(selected = id) }

    /** Every installed source; each adds its matches as it answers. */
    fun search() {
        val query = _state.value.link?.query?.trim().orEmpty()
        val mine = ++generation
        searching?.cancel()
        updateLink { it.copy(results = emptyList(), selected = null, searching = query.isNotEmpty(), error = null) }
        if (query.isEmpty()) return
        searching = viewModelScope.launch {
            try {
                tracking.core.globalSearch(query) { source ->
                    // On the core's thread, maybe after the user searched again.
                    if (mine == generation) {
                        val found = source.items.distinctBy { it.key }.take(PER_SOURCE).map {
                            LinkCandidate(it.sourceId, it.key, it.title, it.coverUrl, source.sourceName)
                        }
                        updateLink { it.copy(results = it.results + found) }
                    }
                }
                if (mine == generation) updateLink { it.copy(searching = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (mine == generation) updateLink { it.copy(searching = false, error = e.uiText()) }
            }
        }
    }

    /**
     * Links (or re-links) the entry. Changing the source of a linked title takes the old title out of
     * the library here only: it is no longer linked, so the tracker keeps the entry.
     */
    fun link() {
        val link = _state.value.link ?: return
        val pick = link.pick ?: return
        if (link.linking) return
        updateLink { it.copy(linking = true, error = null) }
        viewModelScope.launch {
            try {
                val old = link.entry.titleId
                val id = calls.link(_state.value.tracker, link.entry.mediaId, pick.sourceId, pick.key)
                if (old != null && old != id) tracking.core.removeFromLibrary(old)
                closeLink()
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateLink { it.copy(linking = false, error = e.uiText()) }
            }
        }
    }

    fun searchAgain() = act { calls.searchAgain(_state.value.tracker) }

    /** The title stays in the library, the tracker is untouched. */
    fun unlink(entry: TrackedTitle) = act { entry.titleId?.let { calls.unlink(it) } }

    /** Removed on the tracker: keep the title and stop tracking it. */
    fun keep(entry: TrackedTitle) = act { calls.forget(entry.tracker, entry.mediaId) }

    /** Removed on the tracker: take it out of the library too. */
    fun remove(entry: TrackedTitle) = act {
        val id = entry.titleId
        if (id != null) tracking.core.removeFromLibrary(id) else calls.forget(entry.tracker, entry.mediaId)
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch {
            attempt(block)
            load()
        }
    }

    private fun updateLink(change: (LinkSearch) -> LinkSearch) = _state.update { s -> s.copy(link = s.link?.let(change)) }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, message = e.uiText()) }
        }
    }

    private companion object {
        const val PER_SOURCE = 8
        const val RELOAD_GAP_MS = 300L
    }
}
