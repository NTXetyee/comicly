package app.comicly.library

import android.content.res.Resources
import app.comicly.R
import app.comicly.core.LibraryRefreshResult
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.text.DateFormat
import java.util.Date
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** How the last library refresh went. */
sealed interface RefreshStatus {
    data class Checked(val result: LibraryRefreshResult, val at: Long) : RefreshStatus

    /** The automatic refresh found a metered network and "Only on unmetered networks" is on. */
    data object Metered : RefreshStatus
    data class Failed(val error: UiText) : RefreshStatus
}

data class RefreshState(val running: Boolean = false, val status: RefreshStatus? = null)

/**
 * Runs library refreshes, one at a time: the preferred tracker's pull and the source check together
 * (port of the Windows LibraryRefresher). Which titles are checked and what counts as new are the
 * core's rules.
 */
class LibraryRefresher(private val core: CoreGateway) {
    // Outlives the screen that asked: leaving Library must not cancel a refresh.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(RefreshState())
    val state: StateFlow<RefreshState> = _state.asStateFlow()

    /** Pulls the preferred tracker; `force` skips the core's "not again so soon" rule. */
    var trackerPull: suspend (force: Boolean) -> Unit = {}

    /** The app's own check for "Only on unmetered networks" (the core can't see the network). */
    var networkAllowed: () -> Boolean = { true }

    /** Whether the user is looking at the app: then a manual refresh needs no notification. */
    var appInFront: () -> Boolean = { true }

    /** Posts the "new chapters" notification. */
    var notify: (LibraryRefreshResult) -> Unit = {}

    /** Pull to refresh, or (`automatic`) the refresh when the app opens. Ignored while one runs. */
    fun refresh(automatic: Boolean = false): Job = scope.launch {
        if (_state.value.running) return@launch
        _state.update { it.copy(running = true) }
        try {
            run(automatic)
        } finally {
            _state.update { it.copy(running = false) }
        }
    }

    private suspend fun run(automatic: Boolean) = coroutineScope {
        val pull = async {
            try {
                trackerPull(!automatic)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The tracker screens report their own errors; the source check still counts.
            }
        }
        val settings = attempt { core.settings() }.getOrNull()
        val status = if (automatic && settings?.refreshWifiOnly == true && !networkAllowed()) {
            RefreshStatus.Metered
        } else {
            attempt { core.call { refreshLibrary() } }.fold(
                onSuccess = { result ->
                    if (result.newChapters > 0u && settings?.notifyNewChapters != false && (automatic || !appInFront())) notify(result)
                    RefreshStatus.Checked(result, System.currentTimeMillis())
                },
                onFailure = { RefreshStatus.Failed(it.uiText()) },
            )
        }
        pull.await()
        _state.update { it.copy(status = status) }
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    companion object {
        private val instances = WeakHashMap<CoreGateway, LibraryRefresher>()

        /** The one refresher of this core. */
        @Synchronized
        fun of(core: CoreGateway): LibraryRefresher = instances.getOrPut(core) { LibraryRefresher(core) }
    }
}

/** "Checked 12 titles at 9:41 PM: 3 new chapters." Null when there is nothing to say. */
fun RefreshStatus.text(resources: Resources): String? = when (this) {
    RefreshStatus.Metered -> resources.getString(R.string.refresh_metered)
    is RefreshStatus.Failed -> resources.getString(R.string.refresh_failed, error.resolve(resources))
    is RefreshStatus.Checked -> {
        val time = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(at))
        val checked = result.checked.toInt()
        val failed = result.failed.toInt()
        if (checked == 0 && failed == 0) {
            // An empty library says so itself; a skipped one is the settings' doing.
            if (result.skipped == 0u) null else resources.getString(R.string.refresh_all_skipped, time)
        } else {
            val found = result.newChapters.toInt()
            val summary = resources.getString(
                R.string.refresh_checked,
                resources.getQuantityString(R.plurals.titles_count, checked, checked),
                time,
                if (found == 0) resources.getString(R.string.refresh_nothing_new)
                else resources.getQuantityString(R.plurals.new_chapters_count, found, found),
            )
            if (failed == 0) summary else "$summary ${resources.getQuantityString(R.plurals.refresh_titles_failed, failed, failed)}"
        }
    }
}

/** Notification body: "3 new chapters of Ashen Crown and 2 more." */
fun notificationText(resources: Resources, result: LibraryRefreshResult): String {
    val count = result.newChapters.toInt()
    val what = resources.getQuantityString(R.plurals.new_chapters_count, count, count)
    val titles = result.updatedTitles
    return when (titles.size) {
        0 -> resources.getString(R.string.notification_new, what)
        1 -> resources.getString(R.string.notification_new_of, what, titles[0])
        2 -> resources.getString(R.string.notification_new_of_two, what, titles[0], titles[1])
        else -> resources.getString(R.string.notification_new_of_more, what, titles[0], titles.size - 1)
    }
}
