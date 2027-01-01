package app.comicly.ui.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.ManualEntry
import app.comicly.core.ManualSearchResult
import app.comicly.core.ManualTracker
import app.comicly.core.TrackedTitle
import app.comicly.core.Tracker
import app.comicly.core.TrackerSearchResult
import app.comicly.core.TrackerStatus
import app.comicly.tracking.Tracking
import app.comicly.ui.common.UiText
import app.comicly.ui.common.displayName
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Status, chapters and score as typed. An empty number field changes nothing. */
data class EntryForm(val status: TrackerStatus, val progress: String, val score: String) {
    val progressValue: Int? get() = progress.trim().toIntOrNull()?.takeIf { it >= 0 }
    val scoreValue: Double? get() = score.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0 }

    fun differs(from: TrackerStatus, chapters: Int, points: Double): Boolean =
        status != from || progressValue.let { it != null && it != chapters } || scoreValue.let { it != null && it != points }

    companion object {
        fun of(status: TrackerStatus, progress: Int, score: Double) = EntryForm(status, progress.toString(), scoreText(score))
    }
}

private fun formOf(e: TrackedTitle) = EntryForm.of(e.status, e.progress.toInt(), e.score)

/** A title found on a tracker, preferred or edited by hand. */
data class FoundTitle(
    val id: String,
    val title: String,
    val coverUrl: String?,
    val format: String,
    val year: Int?,
    val chapters: Int,
    val listStatus: TrackerStatus?,
    val listProgress: Int,
    val preferred: TrackerSearchResult? = null,
    val manual: ManualSearchResult? = null,
)

private fun TrackerSearchResult.found() = FoundTitle(
    mediaId.toString(), title, coverUrl, format, year, chapters.toInt(), listStatus, listProgress.toInt(), preferred = this,
)

private fun ManualSearchResult.found() = FoundTitle(
    remoteId, title, coverUrl, format, year, chapters.toInt(), listStatus, listProgress.toInt(), manual = this,
)

data class SearchState(
    val query: String = "",
    val results: List<FoundTitle> = emptyList(),
    val selected: String? = null,
    /** Null: the core decides. */
    val status: TrackerStatus? = null,
    val searching: Boolean = false,
    /** Why there is nothing to pick. */
    val message: UiText? = null,
    val searched: Boolean = false,
) {
    val pick: FoundTitle? get() = results.firstOrNull { it.id == selected }
}

/** M7 (edit) or M8 (find) on a tracker edited by hand. Nothing is sent until Save or Track. */
data class ManualPage(
    val info: ManualTracker,
    val entry: ManualEntry?,
    val form: EntryForm,
    val search: SearchState,
    val note: UiText? = null,
) {
    val tracker: Tracker get() = info.tracker

    /** Against what the tracker has: the chapters read here count as a change. */
    val changed: Boolean get() = entry != null && form.differs(entry.status, entry.progress.toInt(), entry.score)
}

enum class SendState { SYNCED, SENDING, WAITING }

data class TrackingSheetState(
    val loading: Boolean = true,
    val title: String = "",
    val preferred: Tracker = Tracker.ANI_LIST,
    val signedIn: Boolean = false,
    val entry: TrackedTitle? = null,
    val send: SendState = SendState.SYNCED,
    val form: EntryForm = EntryForm(TrackerStatus.READING, "0", "0"),
    val search: SearchState = SearchState(),
    val others: List<ManualTracker> = emptyList(),
    val manual: ManualPage? = null,
    val busy: Boolean = false,
    val error: UiText? = null,
    /** Saved, tracked or stopped: the sheet closes and the title page shows it. */
    val closed: Boolean = false,
) {
    val removed: Boolean get() = entry?.removed == true
    val searching: Boolean get() = signedIn && entry == null
    val changed: Boolean get() = entry?.let { !it.removed && form.differs(it.status, it.progress.toInt(), it.score) } == true

    /** AniList takes the score in the user's own format, MangaBaka out of 100, the others out of 10. */
    val scoreMax: Int get() = if (preferred == Tracker.ANI_LIST || preferred == Tracker.MANGA_BAKA) 100 else 10
}

/** M6 tracking sheet of one library title. */
class TrackingSheetViewModel(private val tracking: Tracking, private val titleId: Long) : ViewModel() {
    private val calls = tracking.calls
    private val _state = MutableStateFlow(TrackingSheetState())
    val state: StateFlow<TrackingSheetState> = _state.asStateFlow()
    private var loading: Job? = null
    private var searching: Job? = null
    private var manualJob: Job? = null

    init {
        viewModelScope.launch { tracking.core.events.filter { it == CoreEvent.TrackersChanged }.collect { load() } }
        load()
    }

    fun load(): Job {
        loading?.cancel()
        return viewModelScope.launch {
            attempt {
                val preferred = calls.preferred()
                val signedIn = calls.account(preferred) != null
                val entry = calls.entry(titleId)
                val waiting = if (entry != null && signedIn) calls.queue(preferred).filter { it.mediaId == entry.mediaId } else emptyList()
                val others = calls.manualTrackers(titleId)
                val name = tracking.core.library(null).firstOrNull { it.titleId == titleId }?.name.orEmpty()
                _state.update { s ->
                    // What the user has typed stays; an untouched form follows the entry.
                    val untouched = s.entry == null || s.form == formOf(s.entry)
                    s.copy(
                        loading = false,
                        title = name,
                        preferred = preferred,
                        signedIn = signedIn,
                        entry = entry,
                        send = when {
                            waiting.isEmpty() -> SendState.SYNCED
                            waiting.any { it.error != null } -> SendState.WAITING
                            else -> SendState.SENDING
                        },
                        form = if (entry != null && untouched) formOf(entry) else s.form,
                        others = others,
                    )
                }
                val s = _state.value
                // Not while another tracker's page is open: that one has its own search.
                if (s.manual == null && s.searching && !s.search.searched) search(name)
            }
        }.also { loading = it }
    }

    fun edit(form: EntryForm) = _state.update { s ->
        val page = s.manual
        if (page == null) s.copy(form = form) else s.copy(manual = page.copy(form = form))
    }

    fun setQuery(query: String) = updateSearch { it.copy(query = query) }

    fun select(id: String) = updateSearch { it.copy(selected = id) }

    fun setNewStatus(status: TrackerStatus?) = updateSearch { it.copy(status = status) }

    /** Searches the tracker whose page is open; [query] defaults to what is typed. */
    fun search(query: String? = null) {
        val manual = _state.value.manual?.tracker
        val tracker = manual ?: _state.value.preferred
        val text = (query ?: (_state.value.manual?.search ?: _state.value.search).query).trim()
        updateSearch { it.copy(query = text, searched = true) }
        if (text.isEmpty()) return
        if (manual != null && text.length < 3) {
            updateSearch { it.copy(message = UiText.res(R.string.sheet_search_short)) }
            return
        }
        searching?.cancel()
        updateSearch { it.copy(results = emptyList(), selected = null, searching = true, message = null) }
        searching = viewModelScope.launch {
            try {
                val found = if (manual == null) {
                    calls.search(tracker, text).map { it.found() }
                } else {
                    calls.manualSearch(tracker, text).map { it.found() }
                }
                updateSearch {
                    it.copy(
                        results = found,
                        searching = false,
                        message = UiText.res(R.string.sheet_nothing_found, tracker.displayName).takeIf { found.isEmpty() },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateSearch { it.copy(searching = false, message = e.uiText()) }
            }
        }
    }

    /** The primary button: Save the entry, or Track the picked result. */
    fun confirm() {
        val s = _state.value
        if (s.busy) return
        val page = s.manual
        when {
            page == null && s.entry != null -> {
                if (!s.changed) return
                val e = s.entry
                val f = s.form
                act {
                    calls.update(
                        titleId,
                        f.status.takeIf { it != e.status },
                        f.progressValue?.takeIf { it != e.progress.toInt() },
                        f.scoreValue?.takeIf { it != e.score }?.coerceAtMost(s.scoreMax.toDouble()),
                    )
                    _state.update { it.copy(closed = true) }
                }
            }
            page == null -> {
                val pick = s.search.pick?.preferred ?: return
                act {
                    calls.track(titleId, pick, s.search.status)
                    _state.update { it.copy(closed = true) }
                }
            }
            page.entry != null -> {
                if (!page.changed) return
                val f = page.form
                act {
                    calls.manualSave(
                        titleId,
                        page.tracker,
                        f.status,
                        f.progressValue ?: page.entry.progress.toInt(),
                        (f.scoreValue ?: page.entry.score).coerceAtMost(page.info.scoreMax.toDouble()),
                    )
                    closeManual()
                }
            }
            else -> {
                val pick = page.search.pick?.manual ?: return
                act {
                    calls.manualTrack(titleId, page.tracker, pick, page.search.status)
                    closeManual()
                }
            }
        }
    }

    /** Stops tracking on the open page's tracker, or else on the preferred one. */
    fun stop(remove: Boolean) {
        val s = _state.value
        val page = s.manual
        if (page != null) {
            act {
                calls.manualStop(titleId, page.tracker, remove)
                closeManual()
            }
            return
        }
        val entry = s.entry ?: return
        act {
            when {
                // Gone from the tracker already: only this device still keeps it.
                entry.removed -> calls.forget(entry.tracker, entry.mediaId)
                remove -> calls.removeEntry(titleId)
                else -> calls.unlink(titleId)
            }
            if (entry.removed) load().join() else _state.update { it.copy(closed = true) }
        }
    }

    fun openManual(info: ManualTracker) {
        searching?.cancel()
        val entry = info.entry
        // A search that didn't finish starts again when the user comes back.
        _state.update { if (it.search.searching) it.copy(search = it.search.copy(searching = false, searched = false)) else it }
        _state.update {
            val form = entry?.let { e -> prefill(e, info) } ?: EntryForm(TrackerStatus.READING, "0", "0")
            it.copy(manual = ManualPage(info, entry, form, SearchState(query = it.title)), error = null)
        }
        if (entry == null) {
            search(_state.value.title)
        } else {
            refreshManual(info, entry)
        }
    }

    /** M7: the chapters read here are prefilled when they are ahead. */
    private fun prefill(e: ManualEntry, info: ManualTracker) =
        EntryForm.of(e.status, maxOf(e.progress.toInt(), info.localProgress.toInt()), e.score)

    /** Shows what the tracker has now; when it can't be read, what was saved here stays. */
    private fun refreshManual(info: ManualTracker, saved: ManualEntry) {
        manualJob?.cancel()
        manualJob = viewModelScope.launch {
            try {
                val fresh = calls.manualRefresh(titleId, info.tracker)
                updateManual(info.tracker) { page ->
                    if (fresh == null) {
                        page.copy(entry = null, note = UiText.res(R.string.sheet_gone, info.tracker.displayName))
                    } else {
                        val untouched = page.form == prefill(saved, info)
                        page.copy(entry = fresh, form = if (untouched) prefill(fresh, info) else page.form)
                    }
                }
                if (fresh == null && _state.value.manual?.tracker == info.tracker) search(_state.value.title)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                updateManual(info.tracker) { it.copy(note = UiText.res(R.string.sheet_stale, e.uiText())) }
            }
        }
    }

    fun closeManual() {
        manualJob?.cancel()
        searching?.cancel()
        _state.update { it.copy(manual = null, error = null) }
        load()
    }

    private fun updateSearch(change: (SearchState) -> SearchState) = _state.update { s ->
        val page = s.manual
        if (page == null) s.copy(search = change(s.search)) else s.copy(manual = page.copy(search = change(page.search)))
    }

    private fun updateManual(tracker: Tracker, change: (ManualPage) -> ManualPage) = _state.update { s ->
        val page = s.manual?.takeIf { it.tracker == tracker }
        if (page == null) s else s.copy(manual = change(page))
    }

    private fun act(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            attempt(block)
            _state.update { it.copy(busy = false) }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, error = e.uiText()) }
        }
    }
}
