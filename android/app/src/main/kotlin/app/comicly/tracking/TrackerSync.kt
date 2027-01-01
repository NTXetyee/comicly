package app.comicly.tracking

import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.Tracker
import app.comicly.core.TrackerSyncResult
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How the preferred tracker's sync stands, for as long as the app runs. */
data class SyncState(
    /** The tracker the rest is about; null before the first sync. */
    val tracker: Tracker? = null,
    val busy: Boolean = false,
    /** What the last sync that ran did, and when it finished. */
    val result: TrackerSyncResult? = null,
    val at: Long? = null,
    /** Why the last sync didn't finish. */
    val error: UiText? = null,
    /** The sign-in stopped working (revoked or expired). */
    val signInNeeded: Boolean = false,
    /** The automatic source search, while it runs or as it ended. */
    val matching: CoreEvent.TrackerMatching? = null,
)

/**
 * Runs the preferred tracker's syncs for the whole app: on start and when the app comes back (the
 * core skips a pull within 5 minutes), after a sign-in, and on "Sync now".
 */
class TrackerSync(
    private val calls: TrackerCalls,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /** The stored tokens reaching the core; a sync waits for it. */
    var ready: Job? = null

    private var last: Job? = null
    private var lastForced = false

    /** The running sync is for an account that is no longer the preferred one. */
    private var lastStale = false

    /**
     * Starts a sync in the app's scope, so leaving a screen doesn't stop it. One that is already
     * running and does at least as much is joined instead.
     */
    @Synchronized
    fun start(force: Boolean): Job {
        val previous = last?.takeIf { it.isActive }
        if (previous != null && !lastStale && (lastForced || !force)) return previous
        lastForced = force
        lastStale = false
        return scope.launch {
            previous?.join()
            run(force)
        }.also { last = it }
    }

    suspend fun sync(force: Boolean) = start(force).join()

    /** A library refresh: always pulls the list. */
    suspend fun pull() = sync(force = true)

    /** Signed out of the preferred tracker, or another one became preferred. */
    @Synchronized
    fun reset() {
        lastStale = true
        _state.value = SyncState()
    }

    fun onMatching(event: CoreEvent.TrackerMatching) {
        _state.update { it.copy(matching = event) }
    }

    private suspend fun run(force: Boolean) {
        ready?.join()
        var tracker: Tracker? = null
        try {
            val preferred = calls.preferred()
            tracker = preferred
            if (calls.account(preferred) == null) return
            _state.update {
                val same = if (it.tracker == null || it.tracker == preferred) it else SyncState()
                same.copy(tracker = preferred, busy = true)
            }
            val result = calls.sync(preferred, force)
            if (result != null) {
                update(preferred) { it.copy(result = result, at = now(), error = null, signInNeeded = false) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tracker?.let { t -> update(t) { it.copy(error = e.uiText(), signInNeeded = e is CoreException.TrackerSignedOut) } }
        } finally {
            tracker?.let { t -> update(t) { it.copy(busy = false) } }
        }
    }

    /** Unless [tracker] was signed out or switched away from while its sync ran. */
    private fun update(tracker: Tracker, change: (SyncState) -> SyncState) {
        _state.update { if (it.tracker == tracker) change(it) else it }
    }
}
