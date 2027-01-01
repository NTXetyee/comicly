package app.comicly.downloads

import android.content.Context
import androidx.core.content.edit
import app.comicly.core.DownloadItem
import app.comicly.core.DownloadState
import app.comicly.data.CoreGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Why the app itself (not the user) holds the queue. */
enum class HoldReason {
    /** No network. */
    NETWORK,

    /** Android stopped the background work (time limit). Ends when the app is opened. */
    SYSTEM,
}

/** What has to survive the process: the core only remembers that the queue is paused, not by whom. */
interface PauseStore {
    /** Reasons the current pause is the app's own. Empty: not ours to resume. */
    var held: Set<String>
    var userPaused: Boolean
    var failedBefore: Set<String>
}

class MemoryPauseStore : PauseStore {
    override var held = emptySet<String>()
    override var userPaused = false
    override var failedBefore = emptySet<String>()
}

class PrefsPauseStore(context: Context) : PauseStore {
    private val prefs = downloadPrefs(context)
    override var held: Set<String>
        get() = prefs.getStringSet("held", null).orEmpty()
        set(value) = prefs.edit { putStringSet("held", value) }
    override var userPaused: Boolean
        get() = prefs.getBoolean("user_paused", false)
        set(value) = prefs.edit { putBoolean("user_paused", value) }
    override var failedBefore: Set<String>
        get() = prefs.getStringSet("failed_before", null).orEmpty()
        set(value) = prefs.edit { putStringSet("failed_before", value) }
}

fun downloadPrefs(context: Context) = context.getSharedPreferences("comicly_downloads", Context.MODE_PRIVATE)

/**
 * The one place that pauses and resumes the queue, so that the app only ever resumes a pause of
 * its own: never one the user (or the core, for a browser check) made.
 */
class DownloadPause(
    private val core: CoreGateway,
    private val store: PauseStore,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val mutex = Mutex()
    private val blocked = mutableSetOf<HoldReason>()
    private val failedAt = HashMap<Long, Long>()
    private var observed = false

    private val _held = MutableStateFlow(reasons(store.held))

    /** The reasons the app is holding the queue right now. */
    val held: StateFlow<Set<HoldReason>> = _held.asStateFlow()

    /** Call with every queue change: remembers when each item failed. */
    suspend fun observe(items: List<DownloadItem>) = mutex.withLock {
        val failed = items.filter { it.state == DownloadState.FAILED }.map { it.id }.toSet()
        failedAt.keys.retainAll(failed)
        // What was already failed when the app first looked is old news.
        failed.forEach { failedAt.getOrPut(it) { if (observed) now() else 0L } }
        observed = true
    }

    /** [reason] applies now: the queue waits, unless somebody else already paused it. */
    suspend fun block(reason: HoldReason) = mutex.withLock {
        blocked += reason
        val held = reasons(store.held)
        if (held.isNotEmpty()) {
            setHeld(held + reason)
            core.call { pauseDownloads() }
            return@withLock
        }
        val items = core.call { downloads() }
        val pending = items.filter { it.state != DownloadState.FAILED }
        val paused = pending.any { it.state == DownloadState.PAUSED }
        // An item listed as queued means the core isn't paused, whatever the user paused before.
        // (A running one proves nothing: it winds down for a while after a pause.)
        if (pending.any { it.state == DownloadState.QUEUED }) store.userPaused = false
        if (paused || store.userPaused) return@withLock
        // Failures of the last seconds are the lost connection's too, not older ones.
        val since = now() - RECENT_FAILURE_MS
        store.failedBefore = items
            .filter { it.state == DownloadState.FAILED && (failedAt[it.id] ?: if (observed) now() else 0L) <= since }
            .map { it.id.toString() }
            .toSet()
        setHeld(setOf(reason))
        core.call { pauseDownloads() }
    }

    /** [reason] is over. Resumes only when nothing else holds the app's own pause. */
    suspend fun unblock(reason: HoldReason) = mutex.withLock {
        blocked -= reason
        val held = reasons(store.held)
        if (reason !in held) return@withLock
        val rest = held - reason
        setHeld(rest)
        if (rest.isNotEmpty()) return@withLock
        // Chapters that failed while the app held the queue (the lost connection) go back in.
        val before = store.failedBefore
        core.call {
            downloads()
                .filter { it.state == DownloadState.FAILED && !it.isChallenge && it.id.toString() !in before }
                .forEach { retryDownload(it.id) }
        }
        store.failedBefore = emptySet()
        core.call { resumeDownloads() }
    }

    /** "Pause all": the user's pause, which the app never lifts. */
    suspend fun userPause() = mutex.withLock {
        store.userPaused = true
        setHeld(emptySet())
        core.call { pauseDownloads() }
    }

    /**
     * "Resume all". While something still blocks (no network) the queue stays paused as the app's
     * own and starts by itself later; returns false then.
     */
    suspend fun userResume(): Boolean = mutex.withLock {
        store.userPaused = false
        if (blocked.isEmpty()) {
            setHeld(emptySet())
            core.call { resumeDownloads() }
            true
        } else {
            setHeld(blocked.toSet())
            core.call { pauseDownloads() }
            false
        }
    }

    private fun setHeld(reasons: Set<HoldReason>) {
        store.held = reasons.map { it.name }.toSet()
        _held.value = reasons
    }

    private fun reasons(names: Set<String>) = HoldReason.entries.filter { it.name in names }.toSet()

    private companion object {
        const val RECENT_FAILURE_MS = 15_000L
    }
}
