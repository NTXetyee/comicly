package app.comicly.ui.migration

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreException
import app.comicly.core.MigrateOptions
import app.comicly.core.SourceInfo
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

enum class MoveStep { PICK, REVIEW, MOVING, DONE }

enum class Search { WAITING, RUNNING, DONE }

/** One selected title on its way through. */
data class MoveRow(
    val titleId: Long,
    val name: String,
    val coverUrl: String?,
    val sourceId: String,
    val sourceName: String,
    val search: Search = Search.WAITING,
    val candidates: List<Candidate> = emptyList(),
    /** Where it will move; null = it stays. */
    val choice: Candidate? = null,
    /** The user chose "Don't move". */
    val skipped: Boolean = false,
    /** It is on a picked source already. */
    val alreadyThere: Boolean = false,
    val failedSources: List<String> = emptyList(),
    val moved: Candidate? = null,
    val error: UiText? = null,
)

/** The sheet where one title's match is corrected. */
data class Correction(val titleId: Long, val query: String = "", val searching: Boolean = false)

data class MoveTitlesUiState(
    val loading: Boolean = true,
    val step: MoveStep = MoveStep.PICK,
    val sources: List<SourceInfo> = emptyList(),
    val targets: Set<String> = emptySet(),
    val rows: List<MoveRow> = emptyList(),
    val keepRead: Boolean = true,
    val keepFolders: Boolean = true,
    val deleteDownloads: Boolean = false,
    val hasDownloads: Boolean = false,
    val correction: Correction? = null,
    /** Titles handled in the current move, of [total]. */
    val done: Int = 0,
    val total: Int = 0,
    val stopping: Boolean = false,
    val error: UiText? = null,
) {
    val searching: Boolean get() = step == MoveStep.REVIEW && rows.any { it.search != Search.DONE }
    val searched: Int get() = rows.count { it.search == Search.DONE }
    val toMove: Int get() = rows.count { it.choice != null }
    val movedCount: Int get() = rows.count { it.moved != null }
    val correcting: MoveRow? get() = correction?.let { c -> rows.firstOrNull { it.titleId == c.titleId } }
}

/**
 * M10 for several titles: search the picked sources for each, let the user correct or skip, then
 * move them one at a time (core `migrate_title`), so each gets exactly the match shown.
 */
class MoveTitlesViewModel(private val core: CoreGateway, private val titleIds: List<Long>) : ViewModel() {
    private val _state = MutableStateFlow(MoveTitlesUiState())
    val state: StateFlow<MoveTitlesUiState> = _state.asStateFlow()

    private var search: Job? = null
    private var correctionSearch: Job? = null

    /** Sources whose browser check the user closed: not asked again for every other title. */
    private val refused = HashMap<String, CoreException>()

    init {
        viewModelScope.launch { load() }
    }

    private suspend fun load() {
        try {
            val sources = core.installedSources()
            val names = sources.associate { it.id to it.name }
            val library = core.library(null).associateBy { it.titleId }
            val rows = titleIds.mapNotNull { library[it] }.map {
                MoveRow(it.titleId, it.name, it.coverUrl, it.sourceId, names[it.sourceId] ?: it.sourceId)
            }
            val downloads = core.call {
                titleIds.mapNotNull { library[it] }.any { downloadedChapters(it.sourceId, it.key).isNotEmpty() }
            }
            // The first source that not every title is on already.
            val target = sources.firstOrNull { s -> rows.any { it.sourceId != s.id } } ?: sources.firstOrNull()
            _state.update {
                it.copy(loading = false, sources = sources, rows = rows, targets = setOfNotNull(target?.id), hasDownloads = downloads)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e.uiText()) }
        }
    }

    fun toggleTarget(sourceId: String) = _state.update {
        it.copy(targets = if (sourceId in it.targets) it.targets - sourceId else it.targets + sourceId)
    }

    fun setKeepRead(on: Boolean) = _state.update { it.copy(keepRead = on) }
    fun setKeepFolders(on: Boolean) = _state.update { it.copy(keepFolders = on) }
    fun setDeleteDownloads(on: Boolean) = _state.update { it.copy(deleteDownloads = on) }

    fun searchAll() {
        val s = _state.value
        if (s.step != MoveStep.PICK || s.targets.isEmpty() || s.rows.isEmpty()) return
        refused.clear()
        _state.update { it.copy(step = MoveStep.REVIEW) }
        search = viewModelScope.launch {
            val targets = s.sources.filter { it.id in s.targets }
            for (row in s.rows) searchRow(row.titleId, targets)
        }
    }

    private suspend fun searchRow(titleId: Long, targets: List<SourceInfo>) {
        val row = update(titleId) { it.copy(search = Search.RUNNING) } ?: return
        val already = targets.any { it.id == row.sourceId }
        val (found, failed) = find(titleId, targets.filter { it.id != row.sourceId }, null)
        update(titleId) {
            it.copy(
                search = Search.DONE,
                candidates = found,
                alreadyThere = already,
                failedSources = failed,
                choice = if (already) null else found.clearMatch(),
            )
        }
    }

    /** The picked sources' matches, best first, and the names of those that couldn't be asked. */
    private suspend fun find(titleId: Long, sources: List<SourceInfo>, query: String?): Pair<List<Candidate>, List<String>> = coroutineScope {
        val answers = sources.map { source ->
            async {
                try {
                    refused[source.id]?.let { throw it }
                    source to core.sourceCall { migrationSearch(titleId, source.id, query) }.take(PER_SOURCE).map { candidate(it, source) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is CoreException.Challenge) refused[source.id] = e
                    source to null
                }
            }
        }.awaitAll()
        answers.flatMap { it.second.orEmpty() }.sortedByDescending { it.match.score } to
            answers.filter { it.second == null }.map { it.first.name }
    }

    private fun update(titleId: Long, change: (MoveRow) -> MoveRow): MoveRow? {
        _state.update { s -> s.copy(rows = s.rows.map { if (it.titleId == titleId) change(it) else it }) }
        return _state.value.rows.firstOrNull { it.titleId == titleId }
    }

    // Correcting one title -------------------------------------------------------------------------

    fun correct(titleId: Long) {
        val row = _state.value.rows.firstOrNull { it.titleId == titleId } ?: return
        if (_state.value.step == MoveStep.REVIEW && row.search == Search.DONE) {
            _state.update { it.copy(correction = Correction(titleId)) }
        }
    }

    fun setCorrectionQuery(query: String) = _state.update { it.copy(correction = it.correction?.copy(query = query)) }

    fun searchCorrection() {
        val s = _state.value
        val row = s.correcting ?: return
        val query = s.correction?.query?.trim()?.ifEmpty { null }
        correctionSearch?.cancel()
        _state.update { it.copy(correction = it.correction?.copy(searching = true)) }
        correctionSearch = viewModelScope.launch {
            refused.clear()
            val (found, failed) = find(row.titleId, s.sources.filter { it.id in s.targets && it.id != row.sourceId }, query)
            // A pick made before stays offered, whatever the new name finds.
            update(row.titleId) { r ->
                val kept = r.choice?.takeIf { pick -> found.none { it.id == pick.id } }
                r.copy(candidates = listOfNotNull(kept) + found, failedSources = failed)
            }
            _state.update { it.copy(correction = it.correction?.copy(searching = false)) }
        }
    }

    /** null = don't move this one. */
    fun choose(candidate: Candidate?) {
        val row = _state.value.correcting ?: return
        update(row.titleId) { it.copy(choice = candidate, skipped = candidate == null) }
        closeCorrection()
    }

    fun closeCorrection() {
        correctionSearch?.cancel()
        _state.update { it.copy(correction = null) }
    }

    // Moving ---------------------------------------------------------------------------------------

    /** Back from the list: the search stops and the sources can be picked again. */
    fun backToPick() {
        if (_state.value.step != MoveStep.REVIEW) return
        search?.cancel()
        closeCorrection()
        _state.update { s ->
            s.copy(
                step = MoveStep.PICK,
                rows = s.rows.map { MoveRow(it.titleId, it.name, it.coverUrl, it.sourceId, it.sourceName) },
            )
        }
    }

    fun move() {
        val s = _state.value
        if (s.step != MoveStep.REVIEW || s.searching || s.toMove == 0) return
        val options = MigrateOptions(s.keepRead, s.keepFolders, s.hasDownloads && s.deleteDownloads)
        _state.update { it.copy(step = MoveStep.MOVING, done = 0, total = s.toMove, stopping = false, correction = null) }
        viewModelScope.launch {
            for (row in s.rows) {
                val pick = row.choice ?: continue
                if (_state.value.stopping) break
                try {
                    core.sourceCall { migrateTitle(row.titleId, pick.match.sourceId, pick.match.key, options) }
                    update(row.titleId) { it.copy(moved = pick) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    update(row.titleId) { it.copy(error = e.uiText()) }
                }
                _state.update { it.copy(done = it.done + 1) }
            }
            _state.update { it.copy(step = MoveStep.DONE) }
        }
    }

    /** The title being moved finishes; the ones after it stay. */
    fun stop() = _state.update { if (it.step == MoveStep.MOVING) it.copy(stopping = true) else it }
}
