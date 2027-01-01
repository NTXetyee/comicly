package app.comicly.ui.tracking

import android.content.res.Resources
import app.comicly.R
import app.comicly.core.SyncKind
import app.comicly.core.SyncLogItem
import app.comicly.core.SyncLogKind
import app.comicly.core.SyncQueueItem
import app.comicly.core.Tracker
import app.comicly.core.TrackerStatus
import app.comicly.ui.common.displayName
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

val TrackerStatus.labelRes: Int
    get() = when (this) {
        TrackerStatus.READING -> R.string.sync_status_reading
        TrackerStatus.PLANNING -> R.string.sync_status_planning
        TrackerStatus.COMPLETED -> R.string.sync_status_completed
        TrackerStatus.ON_HOLD -> R.string.sync_status_on_hold
        TrackerStatus.DROPPED -> R.string.sync_status_dropped
        TrackerStatus.REREADING -> R.string.sync_status_rereading
    }

/** MangaUpdates has no re-reading list. */
fun statusesFor(tracker: Tracker): List<TrackerStatus> =
    if (tracker == Tracker.MANGA_UPDATES) TrackerStatus.entries - TrackerStatus.REREADING else TrackerStatus.entries

/** "87", "8.5": no trailing zeros. */
fun scoreText(score: Double): String {
    val hundredths = (score * 100).roundToLong()
    return if (hundredths % 100 == 0L) (hundredths / 100).toString() else (hundredths / 100.0).toString()
}

/** The status the core writes into the log and the queue. */
private fun Resources.logStatus(raw: String): String = when (raw) {
    "CURRENT" -> getString(R.string.sync_status_reading)
    "PLANNING" -> getString(R.string.sync_status_planning)
    "COMPLETED" -> getString(R.string.sync_status_completed)
    "PAUSED" -> getString(R.string.sync_status_on_hold)
    "DROPPED" -> getString(R.string.sync_status_dropped)
    "REPEATING" -> getString(R.string.sync_status_rereading)
    else -> raw
}

/** The tracker folder a new title went into, as the log names it. */
private fun Resources.logFolder(key: String): String = when (key) {
    "reading" -> getString(R.string.sync_status_reading)
    "planning" -> getString(R.string.sync_status_planning)
    "completed" -> getString(R.string.sync_status_completed)
    "on_hold" -> getString(R.string.sync_status_on_hold)
    "dropped" -> getString(R.string.sync_status_dropped)
    "rereading" -> getString(R.string.sync_status_rereading)
    else -> key
}

private fun Resources.named(title: String) = title.ifEmpty { getString(R.string.center_a_title) }

fun logTitle(res: Resources, item: SyncLogItem): String {
    val name = res.named(item.title)
    val tracker = item.tracker.displayName
    return when (item.kind) {
        SyncLogKind.PROGRESS_SENT, SyncLogKind.PROGRESS_PULLED -> res.getString(R.string.log_chapter, name, item.value)
        SyncLogKind.STATUS_SENT, SyncLogKind.STATUS_PULLED -> res.getString(R.string.log_status, name, res.logStatus(item.value))
        SyncLogKind.SCORE_SENT -> res.getString(R.string.log_score, name, item.value)
        SyncLogKind.CREATED -> res.getString(R.string.log_created, name, tracker)
        SyncLogKind.REMOVED -> res.getString(R.string.log_removed, name, tracker)
        SyncLogKind.ADDED -> res.getString(R.string.log_added, name)
        SyncLogKind.REMOVED_ON_TRACKER -> res.getString(R.string.log_removed_there, name, tracker)
    }
}

fun logDetail(res: Resources, item: SyncLogItem, now: Long): String {
    val tracker = item.tracker.displayName
    val previous = item.previous
    val what = when (item.kind) {
        SyncLogKind.PROGRESS_SENT -> when {
            previous == null -> res.getString(R.string.log_sent, tracker)
            (previous.toLongOrNull() ?: 0) > (item.value.toLongOrNull() ?: 0) -> res.getString(R.string.log_sent_lowered, tracker, previous)
            else -> res.getString(R.string.log_sent_had, tracker, previous)
        }
        SyncLogKind.STATUS_SENT, SyncLogKind.SCORE_SENT, SyncLogKind.CREATED, SyncLogKind.REMOVED -> res.getString(R.string.log_sent, tracker)
        SyncLogKind.PROGRESS_PULLED ->
            if (previous == null) res.getString(R.string.log_changed, tracker) else res.getString(R.string.log_pulled_chapter, tracker, previous)
        SyncLogKind.STATUS_PULLED ->
            if (previous == null) res.getString(R.string.log_changed, tracker) else res.getString(R.string.log_pulled_status, tracker, res.logStatus(previous))
        SyncLogKind.ADDED -> res.getString(R.string.log_from, tracker, res.logFolder(item.value))
        SyncLogKind.REMOVED_ON_TRACKER -> res.getString(R.string.log_kept)
    }
    return listOfNotNull(what, ago(res, item.at * 1000, now), res.getString(R.string.log_undone).takeIf { item.undone }).joinToString(" · ")
}

/** What a waiting change will do. */
fun queueTitle(res: Resources, item: SyncQueueItem): String {
    val name = res.named(item.title)
    return when (item.kind) {
        SyncKind.PROGRESS -> res.getString(R.string.log_chapter, name, item.value)
        SyncKind.STATUS -> res.getString(R.string.log_status, name, res.logStatus(item.value))
        SyncKind.SCORE -> res.getString(R.string.log_score, name, item.value)
        SyncKind.REMOVE -> res.getString(R.string.log_to_remove, name, item.tracker.displayName)
    }
}

fun ago(res: Resources, at: Long, now: Long): String {
    val minutes = (now - at) / 60_000
    return when {
        minutes < 1 -> res.getString(R.string.log_just_now)
        minutes < 60 -> res.getString(R.string.log_minutes_ago, minutes.toInt())
        minutes < 24 * 60 -> res.getString(R.string.log_hours_ago, (minutes / 60).toInt())
        else -> {
            val locale = res.configuration.locales[0] ?: Locale.getDefault()
            SimpleDateFormat(android.text.format.DateFormat.getBestDateTimePattern(locale, "dMMM"), locale).format(Date(at))
        }
    }
}
