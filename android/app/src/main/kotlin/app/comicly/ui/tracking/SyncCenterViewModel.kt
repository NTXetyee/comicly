package app.comicly.ui.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.SyncLogItem
import app.comicly.core.SyncLogKind
import app.comicly.core.SyncQueueItem
import app.comicly.core.Tracker
import app.comicly.core.TrackerAccount
import app.comicly.tracking.Tracking
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncCenterState(
    val loading: Boolean = true,
    val tracker: Tracker = Tracker.ANI_LIST,
    val account: TrackerAccount? = null,
    /** The stored token is gone (a lost key, a restored phone). */
    val tokenLost: Boolean = false,
    val queue: List<SyncQueueItem> = emptyList(),
    val log: List<SyncLogItem> = emptyList(),
    val unlinked: Int = 0,
    val removed: Int = 0,
    /** The log entry being undone. */
    val undoing: Long? = null,
    val message: UiText? = null,
) {
    /** When the newest change went out, in epoch milliseconds. */
    val pushedAt: Long?
        get() = log.firstOrNull { it.kind in SENT }?.let { it.at * 1000 }

    private companion object {
        val SENT = setOf(
            SyncLogKind.PROGRESS_SENT, SyncLogKind.STATUS_SENT, SyncLogKind.SCORE_SENT, SyncLogKind.CREATED, SyncLogKind.REMOVED,
        )
    }
}

/** L8 Sync center: what waits, what needs attention, recent changes with undo. */
class SyncCenterViewModel(private val tracking: Tracking) : ViewModel() {
    private val calls = tracking.calls
    private val _state = MutableStateFlow(SyncCenterState())
    val state: StateFlow<SyncCenterState> = _state.asStateFlow()
    private var loading: Job? = null

    init {
        viewModelScope.launch { tracking.core.events.filter { it == CoreEvent.TrackersChanged }.collect { load() } }
        viewModelScope.launch { tracking.sync.state.map { it.busy to it.signInNeeded }.distinctUntilChanged().collect { load() } }
    }

    fun load(): Job {
        loading?.cancel()
        return viewModelScope.launch {
            attempt {
                val tracker = calls.preferred()
                val account = calls.account(tracker)
                val lost = account != null && tracking.core.call { tracking.tokens.load(tracker) == null }
                val titles = if (account != null) calls.titles(tracker) else emptyList()
                val queue = if (account != null) calls.queue(tracker) else emptyList()
                val log = if (account != null) calls.log(LOG_SHOWN) else emptyList()
                _state.update {
                    it.copy(
                        loading = false,
                        tracker = tracker,
                        account = account,
                        tokenLost = lost,
                        queue = queue,
                        log = log,
                        unlinked = titles.count { t -> t.titleId == null && !t.removed },
                        removed = titles.count { t -> t.removed },
                    )
                }
            }
        }.also { loading = it }
    }

    /** Also what tries the waiting changes again. */
    fun syncNow() {
        tracking.sync.start(force = true)
    }

    fun undo(id: Long) {
        if (_state.value.undoing != null) return
        _state.update { it.copy(undoing = id) }
        viewModelScope.launch {
            attempt { calls.undo(id) }
            load().join()
            _state.update { it.copy(undoing = null) }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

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
        const val LOG_SHOWN = 100
    }
}
