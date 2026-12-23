package app.comicly.downloads

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.comicly.MainActivity
import app.comicly.R
import app.comicly.core.DownloadState

/** The "Downloads" channel: silent progress while the queue runs, one notice when it's done. */
object DownloadNotifications {
    const val CHANNEL = "downloads"
    const val PROGRESS_ID = 4101
    const val FINISHED_ID = 4102
    const val ACTION_PAUSE = "app.comicly.downloads.PAUSE"
    const val ACTION_CANCEL_ALL = "app.comicly.downloads.CANCEL_ALL"

    fun createChannel(context: Context) {
        NotificationManagerCompat.from(context).createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_LOW)
                .setName(context.getString(R.string.downloads_channel))
                .setSound(null, null)
                .setVibrationEnabled(false)
                .build(),
        )
    }

    fun progress(context: Context, info: ProgressInfo?): Notification {
        val builder = base(context)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(R.drawable.ic_pause, context.getString(R.string.downloads_notification_pause), action(context, ACTION_PAUSE))
            .addAction(R.drawable.ic_close, context.getString(R.string.downloads_cancel_all), action(context, ACTION_CANCEL_ALL))
        if (info == null) {
            return builder.setContentTitle(context.getString(R.string.downloads_notification_title)).build()
        }
        val item = info.item
        val chapter = item.chapter.number?.let { context.getString(R.string.downloads_notification_chapter, chapterNumber(it)) }
            ?: item.chapter.title?.takeIf { it.isNotBlank() } ?: item.chapter.key
        val total = item.pageCount?.toInt() ?: 0
        val done = item.pagesDone.toInt()
        val text = when {
            item.state == DownloadState.UPSCALING && total > 0 ->
                context.getString(R.string.downloads_upscaling_pages, done, total, item.upscale.toInt())
            item.state == DownloadState.UPSCALING -> context.getString(R.string.downloads_upscaling, item.upscale.toInt())
            total > 0 -> context.getString(R.string.downloads_pages, done, total)
            else -> context.getString(R.string.downloads_starting)
        }
        return builder
            .setContentTitle(context.getString(R.string.downloads_row_title, item.title, chapter))
            .setContentText(text)
            .setSubText(context.getString(R.string.downloads_notification_left, info.left))
            .setProgress(total, done, total == 0)
            .build()
    }

    fun finished(context: Context, finished: Finished): Notification {
        val res = context.resources
        val done = res.getQuantityString(R.plurals.downloads_notification_done, finished.downloaded, finished.downloaded)
        val failed = res.getQuantityString(R.plurals.downloads_notification_failed, finished.failed, finished.failed)
        val title = if (finished.downloaded > 0) R.string.downloads_notification_done_title else R.string.downloads_notification_failed_title
        val text = when {
            finished.failed == 0 -> done
            finished.downloaded == 0 -> failed
            else -> context.getString(R.string.downloads_row_title, done, failed)
        }
        return base(context).setContentTitle(context.getString(title)).setContentText(text).setAutoCancel(true).build()
    }

    /** Does nothing without the permission: downloads work the same. */
    @SuppressLint("MissingPermission")
    fun post(context: Context, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching { NotificationManagerCompat.from(context).notify(id, notification) }
    }

    fun cancel(context: Context, id: Int) = NotificationManagerCompat.from(context).cancel(id)

    private fun base(context: Context) = NotificationCompat.Builder(context, CHANNEL)
        .setSmallIcon(R.drawable.ic_download)
        .setContentIntent(
            PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .putExtra(DownloadsLink.EXTRA, DownloadsLink.DOWNLOADS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )

    private fun action(context: Context, action: String) = PendingIntent.getBroadcast(
        context,
        0,
        Intent(action).setPackage(context.packageName),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** 12 rather than 12.0; 12.5 stays. */
fun chapterNumber(number: Float): String = if (number % 1f == 0f) number.toInt().toString() else number.toString()
