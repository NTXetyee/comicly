package app.comicly.tracking

import android.content.SharedPreferences
import androidx.core.content.edit
import app.comicly.R
import app.comicly.core.Tracker
import app.comicly.core.TrackerSignIn
import app.comicly.ui.common.UiText
import app.comicly.ui.common.displayName
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Which tracker's web sign-in is out in the browser. Any app can send a comicly:// link, so one is
 * taken only while a tracker waits for it, once, and not long after. Kept on disk: Android may end
 * the app while the browser is in front.
 */
class TrackerRedirects(private val prefs: SharedPreferences, private val now: () -> Long = System::currentTimeMillis) {
    fun expect(tracker: Tracker) = prefs.edit {
        putString(TRACKER, tracker.name)
        putLong(SINCE, now())
    }

    fun waiting(): Tracker? {
        val name = prefs.getString(TRACKER, null) ?: return null
        if (now() - prefs.getLong(SINCE, 0) !in 0..LIMIT_MS) return null
        return Tracker.entries.firstOrNull { it.name == name }
    }

    /** The waiting tracker, when [url] is its redirect; it stops waiting then. */
    suspend fun take(url: String, isRedirect: suspend (Tracker, String) -> Boolean): Tracker? {
        val tracker = waiting() ?: return null
        // A second delivery may have run while the core was asked.
        if (!isRedirect(tracker, url) || waiting() != tracker) return null
        prefs.edit {
            remove(TRACKER)
            remove(SINCE)
        }
        return tracker
    }

    private companion object {
        const val TRACKER = "waiting_tracker"
        const val SINCE = "waiting_since"
        const val LIMIT_MS = 15 * 60_000L
    }
}

data class SignInState(
    /** The tracker a sign-in is being finished with. */
    val busy: Tracker? = null,
    /** Signed in; the screen that shows it takes it with [TrackerSignIns.consume]. */
    val done: Tracker? = null,
    val failed: Tracker? = null,
    val error: UiText? = null,
)

/** Finishes sign-ins: checks with the tracker, stores the token, syncs. */
class TrackerSignIns(
    private val calls: TrackerCalls,
    private val tokens: TokenStore,
    private val sync: TrackerSync,
    val redirects: TrackerRedirects,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(SignInState())
    val state: StateFlow<SignInState> = _state.asStateFlow()
    private var attempt = 0

    /** Takes a comicly://auth link. The link holds the token: it is never logged. */
    fun redirect(url: String): Job = scope.launch {
        val tracker = redirects.take(url, calls::isRedirect) ?: return@launch
        if ("error=access_denied" in url) {
            attempt++
            _state.value = SignInState(failed = tracker, error = UiText.res(R.string.signin_refused, tracker.displayName))
            return@launch
        }
        finish(tracker) { calls.signIn(tracker, url) }
    }

    /** The password goes to the core once and isn't kept. */
    fun password(tracker: Tracker, user: String, password: String): Job =
        scope.launch { finish(tracker) { calls.signInPassword(tracker, user, password) } }

    fun consume() {
        _state.update { it.copy(done = null, failed = null, error = null) }
    }

    /** The user closed the dialog: a sign-in still running finishes without opening anything. */
    fun dismiss() {
        attempt++
        _state.value = SignInState()
    }

    private suspend fun finish(tracker: Tracker, signIn: suspend () -> TrackerSignIn) {
        val mine = ++attempt
        _state.value = SignInState(busy = tracker)
        try {
            val result = signIn()
            tokens.save(tracker, result.token)
            if (calls.preferred() == tracker) {
                sync.reset()
                sync.start(force = true)
            }
            if (mine == attempt) _state.value = SignInState(done = tracker)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (mine == attempt) _state.value = SignInState(failed = tracker, error = e.uiText())
        }
    }
}
