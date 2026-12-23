package app.comicly.downloads

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import app.comicly.core.CoreEvent
import app.comicly.core.DownloadItem
import app.comicly.data.CoreGateway
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Android's side of the queue: when the worker runs, and when the finished notice shows. */
class DownloadHost(
    private val context: Context,
    private val core: CoreGateway,
    val pause: DownloadPause,
    private val isOnline: () -> Boolean,
    private val inFront: () -> Boolean,
    private val startWorker: () -> Unit = { enqueueDownloadWork(context) },
    private val waitForNetwork: () -> Unit = { enqueueReconnectWork(context) },
) {
    private val mutex = Mutex()
    private val tally = FinishTally()
    private val running = AtomicBoolean()
    private val requested = AtomicBoolean()

    suspend fun queue(): List<DownloadItem> = core.call { downloads() }

    /** Handles one core event; call in order, from one coroutine. */
    suspend fun onEvent(event: CoreEvent) {
        when (event) {
            is CoreEvent.ChapterDownloaded -> tally.downloaded(event.sourceId, event.mangaKey, event.chapterKey)
            CoreEvent.DownloadsChanged -> sync()
            else -> Unit
        }
    }

    suspend fun sync() = mutex.withLock {
        val items = queue()
        pause.observe(items)
        tally.queue(items)?.let { finished ->
            if (!inFront()) {
                DownloadNotifications.post(context, DownloadNotifications.FINISHED_ID, DownloadNotifications.finished(context, finished))
            }
        }
        when {
            // Held, a chapter still listed as running is only winding down.
            hasActiveWork(items) && pause.held.value.isEmpty() ->
                if (!running.get() && requested.compareAndSet(false, true)) startWorker()
            HoldReason.NETWORK in pause.held.value && items.isNotEmpty() -> waitForNetwork()
        }
    }

    /** The app came to the front: whatever Android stopped may continue. */
    suspend fun opened() {
        requested.set(false)
        pause.unblock(HoldReason.SYSTEM)
        sync()
    }

    suspend fun networkChanged(online: Boolean) {
        if (online) pause.unblock(HoldReason.NETWORK) else pause.block(HoldReason.NETWORK)
        sync()
    }

    /** False while there's still no usable network. */
    suspend fun reconnected(): Boolean {
        val online = isOnline()
        if (online) networkChanged(true)
        return online
    }

    fun workerStarted() {
        running.set(true)
    }

    suspend fun stoppedBySystem() {
        // In front the process stays anyway and the core carries on.
        if (!inFront()) pause.block(HoldReason.SYSTEM)
    }

    /** Looks again: items may have arrived while the worker was ending. */
    suspend fun workerEnded() {
        running.set(false)
        requested.set(false)
        // Not from a stopped worker: WorkManager runs that one again itself.
        if (currentCoroutineContext().isActive) {
            runCatching { sync() }.onFailure { if (it is CancellationException) throw it }
        }
    }

    suspend fun cancelAll() = core.call { cancelAllDownloads() }
}

private fun enqueueDownloadWork(context: Context) {
    runCatching {
        // Only asked for when no worker runs here. Replaced, not kept: one that is just ending, or
        // waiting out a system stop, must not swallow the request.
        WorkManager.getInstance(context).enqueueUniqueWork(
            "downloads",
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DownloadWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build(),
        )
    }
}

private fun enqueueReconnectWork(context: Context) {
    runCatching {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "downloads-reconnect",
            ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<ReconnectWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build(),
        )
    }
}
