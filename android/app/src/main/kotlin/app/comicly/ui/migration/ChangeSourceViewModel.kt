package app.comicly.ui.migration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.MigrateOptions
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChangeSourceUiState(
    val currentName: String = "",
    val currentLanguage: String? = null,
    /** Chapters stored for the title where it is now. */
    val currentChapters: Int? = null,
    val hasDownloads: Boolean = false,
    val query: String = "",
    val searching: Boolean = true,
    /** There is no other installed source to move to. */
    val noOtherSource: Boolean = false,
    val candidates: List<Candidate> = emptyList(),
    val failedSources: List<String> = emptyList(),
    val selected: Pair<String, String>? = null,
    val keepRead: Boolean = true,
    val keepFolders: Boolean = true,
    val deleteDownloads: Boolean = false,
    val moving: Boolean = false,
    val error: UiText? = null,
    /** The title's new source and key, once moved. */
    val moved: Pair<String, String>? = null,
) {
    val pick: Candidate? get() = candidates.firstOrNull { it.id == selected }
    val canSwitch: Boolean get() = pick != null && !moving && moved == null
}

/** M10: every other installed source is searched for one library title, then it moves (core `migrate_title`). */
class ChangeSourceViewModel(private val core: CoreGateway, private val titleId: Long) : ViewModel() {
    private val _state = MutableStateFlow(ChangeSourceUiState())
    val state: StateFlow<ChangeSourceUiState> = _state.asStateFlow()

    private var search: Job? = null
    private var started = false
    private var sourceId = ""

    /** Loads and searches, once per opening of the sheet. */
    fun start() {
        if (started) return
        started = true
        search = viewModelScope.launch {
            if (load()) searchSources(null)
        }
    }

    /** The sheet closed: the next opening starts fresh. */
    fun reset() {
        if (_state.value.moving) return
        search?.cancel()
        started = false
        _state.value = ChangeSourceUiState()
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query) }

    /** A blank query searches the title's own name again. */
    fun submit() {
        if (_state.value.moving || _state.value.noOtherSource || sourceId.isEmpty()) return
        search?.cancel()
        search = viewModelScope.launch { searchSources(_state.value.query.trim().ifEmpty { null }) }
    }

    fun select(candidate: Candidate) {
        if (!_state.value.moving) _state.update { it.copy(selected = candidate.id, error = null) }
    }

    fun setKeepRead(on: Boolean) = _state.update { it.copy(keepRead = on) }
    fun setKeepFolders(on: Boolean) = _state.update { it.copy(keepFolders = on) }
    fun setDeleteDownloads(on: Boolean) = _state.update { it.copy(deleteDownloads = on) }

    private suspend fun load(): Boolean = try {
        val title = core.library(null).firstOrNull { it.titleId == titleId }
        if (title == null) {
            _state.update { it.copy(searching = false, error = UiText.res(R.string.error_title_not_found)) }
            false
        } else {
            sourceId = title.sourceId
            val source = core.installedSources().firstOrNull { it.id == title.sourceId }
            // An imported title's id says nothing; the backup named the source.
            val from = if (source == null) core.call { titlesWithoutSource() }.firstOrNull { it.titleId == titleId }?.from.orEmpty() else ""
            val chapters = runCatching { core.call { storedChapters(title.sourceId, title.key) }.size }.getOrNull()
            val downloads = runCatching { core.call { downloadedChapters(title.sourceId, title.key) }.isNotEmpty() }.getOrDefault(false)
            _state.update {
                it.copy(
                    currentName = source?.name ?: from.ifEmpty { title.sourceId },
                    currentLanguage = source?.languages?.singleOrNull(),
                    currentChapters = chapters?.takeIf { n -> n > 0 },
                    hasDownloads = downloads,
                )
            }
            true
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _state.update { it.copy(searching = false, error = e.uiText()) }
        false
    }

    private suspend fun searchSources(query: String?) = coroutineScope {
        _state.update {
            it.copy(searching = true, candidates = emptyList(), selected = null, failedSources = emptyList(), error = null)
        }
        val others = try {
            core.installedSources().filter { it.id != sourceId }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(searching = false, error = e.uiText()) }
            return@coroutineScope
        }
        if (others.isEmpty()) {
            _state.update { it.copy(searching = false, noOtherSource = true) }
            return@coroutineScope
        }
        val counting = this
        others.map { source ->
            async {
                try {
                    val found = core.sourceCall { migrationSearch(titleId, source.id, query) }
                        .take(PER_SOURCE).map { candidate(it, source) }
                    _state.update { it.copy(candidates = it.candidates.merged(found)) }
                    // Beside the other sources' searches: a count never holds the results back.
                    counting.launch { found.forEach { count(it) } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _state.update { it.copy(failedSources = it.failedSources + source.name) }
                }
            }
        }.awaitAll()
        _state.update { s ->
            s.copy(searching = false, selected = s.selected ?: s.candidates.firstOrNull { it.confident }?.id)
        }
    }

    // Not sourceCall: a browser check must not open just to count chapters.
    private suspend fun count(candidate: Candidate) {
        val chapters = try {
            core.call { chapters(candidate.match.sourceId, candidate.match.key) }.size
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        _state.update { s ->
            s.copy(
                candidates = s.candidates.map {
                    if (it.id == candidate.id) it.copy(chapters = chapters, countFailed = chapters == null) else it
                },
            )
        }
    }

    fun switch() {
        val s = _state.value
        val pick = s.pick ?: return
        if (!s.canSwitch) return
        _state.update { it.copy(moving = true, error = null) }
        viewModelScope.launch {
            try {
                val options = MigrateOptions(s.keepRead, s.keepFolders, s.hasDownloads && s.deleteDownloads)
                core.sourceCall { migrateTitle(titleId, pick.match.sourceId, pick.match.key, options) }
                search?.cancel()
                _state.update { it.copy(moving = false, moved = pick.id) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(moving = false, error = e.uiText()) }
            }
        }
    }
}
