package app.comicly.downloads

import app.comicly.core.DownloadItem
import app.comicly.core.DownloadState
import java.util.Locale

// Pure reads of the core's queue. The core owns order, states and retries.

/**
 * Something the core is working on or about to: the process has to stay alive. Paused and failed
 * items don't count, nor do chapters waiting to be upscaled (that can wait for hours).
 */
fun hasActiveWork(items: List<DownloadItem>): Boolean = items.any {
    it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING || it.state == DownloadState.UPSCALING
}

/** A failed item whose error is the page of a browser check (B6). */
val DownloadItem.isChallenge: Boolean
    get() = state == DownloadState.FAILED && error?.startsWith("http", ignoreCase = true) == true

/** What the progress notification shows: the chapter being worked on and how many are left. */
data class ProgressInfo(val item: DownloadItem, val left: Int)

fun progressOf(items: List<DownloadItem>): ProgressInfo? {
    val current = items.firstOrNull { it.state == DownloadState.DOWNLOADING || it.state == DownloadState.UPSCALING }
        ?: items.firstOrNull { it.state == DownloadState.QUEUED }
        ?: return null
    return ProgressInfo(current, items.count { it.state != DownloadState.FAILED })
}

/** "1.42 GB", "618 MB", "12 KB". */
fun formatBytes(bytes: Long, locale: Locale = Locale.getDefault()): String {
    if (bytes < 1000) return "$bytes bytes"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes / 1024.0
    var unit = 0
    while (value >= 1000 && unit < units.lastIndex) {
        value /= 1024
        unit++
    }
    val decimals = if (value < 10) 2 else if (value < 100) 1 else 0
    val number = java.text.NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = decimals }.format(value)
    return "$number ${units[unit]}"
}
