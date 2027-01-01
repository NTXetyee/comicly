package app.comicly.downloads

import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkInfo
import androidx.work.WorkerParameters
import app.comicly.core.DownloadItem
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** At most about two notification updates a second. */
const val UPDATE_MS = 500L

/** How long the queue must look idle before the service ends: a chapter may be handing over. */
private const val IDLE_MS = 2_000L

/**
 * Returns when the core has nothing left to work on (empty, paused, or only failed items). Polling
 * keeps the updates at a steady pace whatever the core reports.
 */
suspend fun keepAlive(queue: suspend () -> List<DownloadItem>, onProgress: suspend (ProgressInfo) -> Unit) {
    var idle = 0L
    var last: ProgressInfo? = null
    while (true) {
        val items = queue()
        if (hasActiveWork(items)) {
            idle = 0
            val info = progressOf(items)
            if (info != null && info != last) {
                last = info
                onProgress(info)
            }
        } else {
            // Nothing to wait for when it was idle from the start.
            if (last == null || idle >= IDLE_MS) return
            idle += UPDATE_MS
        }
        delay(UPDATE_MS)
    }
}

/**
 * Keeps the process alive while the core's own thread downloads; it downloads nothing itself.
 * Without a foreground service (Android refused it) Android may stop it after a while, and the
 * queue then waits for the app to be opened.
 */
class DownloadWorker(context: Context, params: WorkerParameters, private val host: () -> DownloadHost?) :
    CoroutineWorker(context, params) {

    constructor(context: Context, params: WorkerParameters) : this(context, params, { DownloadsRuntime.host })

    override suspend fun doWork(): Result {
        val host = host() ?: return Result.success()
        var foreground = false
        host.workerStarted()
        try {
            keepAlive(host::queue) { info ->
                val notification = DownloadNotifications.progress(applicationContext, info)
                if (foreground) {
                    DownloadNotifications.post(applicationContext, DownloadNotifications.PROGRESS_ID, notification)
                } else {
                    foreground = tryForeground(foregroundInfo(info))
                    // Refused (started from the background, Android 12+): an ordinary notification.
                    if (!foreground) DownloadNotifications.post(applicationContext, DownloadNotifications.PROGRESS_ID, notification)
                }
            }
        } catch (e: CancellationException) {
            // Android took the work away (dataSync time limit, quota): pause cleanly. Not when the
            // app itself replaced this worker with a new one.
            if (Build.VERSION.SDK_INT < 31 || stopReason != WorkInfo.STOP_REASON_CANCELLED_BY_APP) {
                withContext(NonCancellable) { host.stoppedBySystem() }
            }
            throw e
        } catch (e: Exception) {
            Log.w("Comicly", "Download service ended early: ${e.javaClass.simpleName}")
        } finally {
            DownloadNotifications.cancel(applicationContext, DownloadNotifications.PROGRESS_ID)
            host.workerEnded()
        }
        return Result.success()
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        foregroundInfo(host()?.let { progressOf(it.queue()) })

    private fun foregroundInfo(info: ProgressInfo?): ForegroundInfo {
        val notification = DownloadNotifications.progress(applicationContext, info)
        return if (Build.VERSION.SDK_INT >= 29) {
            ForegroundInfo(DownloadNotifications.PROGRESS_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(DownloadNotifications.PROGRESS_ID, notification)
        }
    }

    private suspend fun tryForeground(info: ForegroundInfo): Boolean = try {
        setForeground(info)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Comicly", "No foreground service: ${e.javaClass.simpleName}")
        false
    }
}

/** Runs when a connection is back after the app went away while the queue waited for one. */
class ReconnectWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (DownloadsRuntime.host?.reconnected() == false) Result.retry() else Result.success()
}
