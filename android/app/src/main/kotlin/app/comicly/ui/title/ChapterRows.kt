package app.comicly.ui.title

import android.content.res.Resources
import app.comicly.R
import app.comicly.core.Chapter
import app.comicly.core.ChapterProgress
import app.comicly.core.DownloadState
import app.comicly.core.MangaStatus
import app.comicly.core.ResumePoint
import app.comicly.ui.common.displayName

/** One chapter as the title page shows it. */
data class ChapterRow(
    val chapter: Chapter,
    val progress: ChapterProgress? = null,
    /** All pages are on disk (reads offline). */
    val downloaded: Boolean = false,
    /** In the download queue: queued, downloading, paused or failed. */
    val queueState: DownloadState? = null,
    /** In the queue to be upscaled at this scale; 0 for a plain download or none. */
    val queueUpscale: Int = 0,
    /** Saved upscaled at this scale; 0 when not. */
    val upscaledScale: Int = 0,
    /** How far the running download is, 0 to 1; null before the page count is known. */
    val downloadFraction: Float? = null,
    /** Where Start / Continue opens. */
    val isResume: Boolean = false,
) {
    val key: String get() = chapter.key
    val isRead: Boolean get() = progress?.read == true
    val locked: Boolean get() = chapter.locked
    val upscaled: Boolean get() = upscaledScale > 0

    /** Page (1-based) of a chapter in progress; null otherwise. */
    val pageInProgress: Int? get() = progress?.takeIf { !it.read && it.page > 0u }?.let { it.page.toInt() + 1 }

    /** "Download" would change something. */
    val canDownload: Boolean get() = !downloaded && queueState == null && !locked

    /** "Download upscaled" would change something: not upscaled or on its way to it. */
    val canDownloadUpscaled: Boolean get() = !upscaled && queueUpscale == 0 && !locked
}

/**
 * W5.6: the chapter actions that apply to some chapters. An action shows when it changes at least
 * one of them (Download for one not downloaded or queued, Mark unread for one read or started…).
 */
data class ChapterActions(
    val download: Boolean,
    val deleteDownload: Boolean,
    val markRead: Boolean,
    val markUnread: Boolean,
    val downloadUpscaled: Boolean = false,
) {
    companion object {
        /** [canUpscale]: this device can upscale (M4); "Download upscaled" shows only then. */
        fun of(rows: Collection<ChapterRow>, canUpscale: Boolean = false) = ChapterActions(
            download = rows.any { it.canDownload },
            deleteDownload = rows.any { it.downloaded },
            markRead = rows.any { !it.isRead },
            markUnread = rows.any { it.isRead || it.pageInProgress != null },
            downloadUpscaled = canUpscale && rows.any { it.canDownloadUpscaled },
        )
    }
}

/**
 * The Mark as completed button shows on a library title when everything is read but it isn't in
 * Completed yet, or when the source calls the series completed and Continue is at its last
 * chapter. An ongoing series' newest chapter isn't its end, so it doesn't count.
 */
fun offersMarkCompleted(
    inLibrary: Boolean,
    rows: List<ChapterRow>,
    resumeKey: String?,
    status: MangaStatus?,
    inCompletedFolder: Boolean,
): Boolean {
    if (!inLibrary || rows.isEmpty()) return false
    if (rows.all { it.isRead }) return !inCompletedFolder
    val last = rows.maxByOrNull { it.chapter.number ?: -Float.MAX_VALUE }!!
    return status == MangaStatus.COMPLETED && resumeKey == last.key
}

/** The big button: "Start reading", or "Continue · Chapter 98". */
fun resumeLabel(resources: Resources, resume: ResumePoint): String =
    if (!resume.started) {
        resources.getString(R.string.title_start_reading)
    } else {
        resources.getString(R.string.title_continue, resume.chapter.displayName(resources))
    }
