package app.comicly.ui.updates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.ChapterUpdate
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.data.CoreGateway
import app.comicly.files.OWN_FILES
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

val ChapterUpdate.id: String get() = "$sourceId\n$mangaKey\n${chapter.key}"

data class UpdatesUiState(
    /** Newest first. */
    val items: List<ChapterUpdate> = emptyList(),
    /** Ids of chapters waiting in Downloads. */
    val queued: Set<String> = emptySet(),
    val loading: Boolean = true,
    val hasMore: Boolean = false,
    val selected: Set<String> = emptySet(),
    val message: UiText? = null,
) {
    val selecting: Boolean get() = selected.isNotEmpty()
    val selectedItems: List<ChapterUpdate> get() = items.filter { it.id in selected }

    fun canDownload(item: ChapterUpdate): Boolean = !item.downloaded && item.sourceId != OWN_FILES && !item.chapter.locked && item.id !in queued
}

/** L10: the core's update feed, a page at a time. */
class UpdatesViewModel(private val core: CoreGateway, private val pageSize: Int = 100) : ViewModel() {
    private val _state = MutableStateFlow(UpdatesUiState())
    val state: StateFlow<UpdatesUiState> = _state.asStateFlow()

    private var limit = pageSize
    private val reloads = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch { for (request in reloads) reload() }
        viewModelScope.launch {
            core.events.collect {
                when (it) {
                    CoreEvent.LibraryChanged, CoreEvent.HistoryChanged, CoreEvent.DownloadsChanged, is CoreEvent.ChapterDownloaded ->
                        reloads.trySend(Unit)
                    else -> Unit
                }
            }
        }
        reloads.trySend(Unit)
    }

    /** The list reached its end. */
    fun loadMore() {
        if (!_state.value.hasMore || _state.value.items.size < limit) return
        limit += pageSize
        reloads.trySend(Unit)
    }

    private suspend fun reload() {
        try {
            val size = limit
            val (items, queued) = core.call {
                val items = chapterUpdates(size.toUInt(), 0u)
                val queued = downloads().mapTo(HashSet()) { "${it.sourceId}\n${it.mangaKey}\n${it.chapter.key}" }
                items to queued
            }
            _state.update { state ->
                val unique = items.distinctBy { it.id }
                val ids = unique.mapTo(HashSet()) { it.id }
                state.copy(
                    items = unique,
                    queued = queued,
                    loading = false,
                    hasMore = items.size >= size,
                    selected = state.selected.filterTo(HashSet()) { it in ids },
                )
            }
        } catch (e: CoreException) {
            _state.update { it.copy(loading = false, message = e.uiText()) }
        }
    }

    fun toggle(id: String) = _state.update { it.copy(selected = if (id in it.selected) it.selected - id else it.selected + id) }
    fun selectAll() = _state.update { state -> state.copy(selected = state.items.mapTo(HashSet()) { it.id }) }
    fun endSelection() = _state.update { it.copy(selected = emptySet()) }

    fun download(items: List<ChapterUpdate>) {
        val wanted = items.filter(_state.value::canDownload)
        // Oldest first, so they download in reading order.
        act(wanted.asReversed(), R.plurals.result_queued) { source, manga, chapters ->
            enqueueDownloads(source, manga, chapters.map { it.chapter })
        }
    }

    fun setRead(items: List<ChapterUpdate>, read: Boolean) {
        val wanted = items.filter { it.read != read }
        act(wanted, if (read) R.plurals.result_chapters_read else R.plurals.result_chapters_unread) { source, manga, chapters ->
            markRead(source, manga, chapters.map { it.chapter.key }, read)
        }
    }

    /** Runs [action] once per title; one that fails doesn't hide the others. */
    private fun act(
        items: List<ChapterUpdate>,
        done: Int,
        action: app.comicly.core.Core.(source: String, manga: String, chapters: List<ChapterUpdate>) -> Unit,
    ) {
        _state.update { it.copy(selected = emptySet()) }
        if (items.isEmpty()) return
        viewModelScope.launch {
            var changed = 0
            var error: UiText? = null
            for ((title, chapters) in items.groupBy { it.sourceId to it.mangaKey }) {
                try {
                    core.call { action(title.first, title.second, chapters) }
                    changed += chapters.size
                } catch (e: CoreException) {
                    error = e.uiText()
                }
            }
            _state.update { it.copy(message = error ?: UiText.plural(done, changed)) }
            reloads.trySend(Unit)
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}
