package app.comicly.ui.tracking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.Tracker
import app.comicly.core.TrackerAccount
import app.comicly.tracking.TRACKERS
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

data class TrackingUiState(
    val loading: Boolean = true,
    val preferred: Tracker = Tracker.ANI_LIST,
    /** The trackers that can be the preferred one. */
    val choices: List<Tracker> = emptyList(),
    val accounts: Map<Tracker, TrackerAccount> = emptyMap(),
    /** Accounts whose token is gone (a lost key, a restored phone): they need a new sign-in. */
    val tokenLost: Set<Tracker> = emptySet(),
    /** Titles on the preferred list as last pulled, and what's left to do about them. */
    val listed: Int = 0,
    val unlinked: Int = 0,
    val removed: Int = 0,
    val queued: Int = 0,
    val queueError: String? = null,
    /** How the last "Back up my list" went. */
    val backup: UiText? = null,
    /** Why it didn't; the row shows it. */
    val backupError: UiText? = null,
    val message: UiText? = null,
    /** Why the preferred tracker stayed. */
    val switchError: UiText? = null,
    /** Set after a switch, until the screen shows the first sync. */
    val switched: Boolean = false,
) {
    val account: TrackerAccount? get() = accounts[preferred]
    val others: List<Tracker> get() = TRACKERS.filter { it != preferred }
}

/** T7 Settings › Tracking: the preferred tracker (T13 switches it) and the ones edited by hand. */
class TrackingViewModel(private val tracking: Tracking) : ViewModel() {
    private val calls = tracking.calls
    private val _state = MutableStateFlow(TrackingUiState())
    val state: StateFlow<TrackingUiState> = _state.asStateFlow()
    private var loading: Job? = null

    init {
        viewModelScope.launch { tracking.core.events.filter { it == CoreEvent.TrackersChanged }.collect { reload() } }
        viewModelScope.launch { tracking.sync.state.map { it.busy to it.signInNeeded }.distinctUntilChanged().collect { reload() } }
        viewModelScope.launch { tracking.signIns.state.map { it.done }.distinctUntilChanged().filter { it != null }.collect { reload() } }
    }

    fun reload(): Job {
        loading?.cancel()
        return viewModelScope.launch {
            attempt {
                val preferred = calls.preferred()
                val accounts = TRACKERS.mapNotNull { t -> calls.account(t)?.let { t to it } }.toMap()
                val lost = tracking.core.call { accounts.keys.filter { tracking.tokens.load(it) == null }.toSet() }
                val signedIn = preferred in accounts
                val titles = if (signedIn) calls.titles(preferred) else emptyList()
                val queue = if (signedIn) calls.queue(preferred) else emptyList()
                val choices = calls.preferredChoices()
                _state.update {
                    it.copy(
                        loading = false,
                        preferred = preferred,
                        choices = choices,
                        accounts = accounts,
                        tokenLost = lost,
                        listed = titles.count { t -> !t.removed },
                        unlinked = titles.count { t -> t.titleId == null && !t.removed },
                        removed = titles.count { t -> t.removed },
                        queued = queue.size,
                        queueError = queue.firstNotNullOfOrNull { q -> q.error },
                    )
                }
            }
        }.also { loading = it }
    }

    fun syncNow() {
        tracking.sync.start(force = true)
    }

    fun signOut(tracker: Tracker) {
        viewModelScope.launch {
            attempt { tracking.signOut(tracker) }
            _state.update { it.copy(backup = null, backupError = null) }
            reload()
        }
    }

    /** T13. The core refuses when changes for the old tracker can't be sent first. */
    fun switchTo(tracker: Tracker) {
        viewModelScope.launch {
            try {
                calls.setPreferred(tracker)
                tracking.sync.reset()
                _state.update { it.copy(backup = null, backupError = null) }
                reload().join()
                _state.update { it.copy(switched = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(switchError = e.uiText()) }
            }
        }
    }

    fun switchShown() = _state.update { it.copy(switched = false) }

    fun switchErrorShown() = _state.update { it.copy(switchError = null) }

    fun messageShown() = _state.update { it.copy(message = null) }

    /**
     * Writes the preferred list to the file the user picked. [write] stores the text; [discard]
     * removes the empty file when there is nothing to put in it.
     */
    fun backUp(name: String, write: suspend (String) -> Unit, discard: suspend () -> Unit) {
        _state.update { it.copy(backup = UiText.res(R.string.tracking_backup_saving), backupError = null) }
        viewModelScope.launch {
            try {
                write(calls.export(calls.preferred()))
                _state.update { it.copy(backup = UiText.res(R.string.tracking_backup_saved, name)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { discard() }
                _state.update { it.copy(backup = null, backupError = e.uiText()) }
            }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, message = e.uiText()) }
        }
    }
}
