package app.comicly.downloads

import app.comicly.core.DownloadItem
import app.comicly.core.DownloadState

data class Finished(val downloaded: Int, val failed: Int)

/** Counts one batch of downloads, for a single notification when the queue empties. */
class FinishTally {
    // An upscaled download reports twice (downloaded, upscaled): a set counts it once.
    private val downloaded = HashSet<String>()
    private var oldFailures: Set<Long>? = null

    fun downloaded(sourceId: String, mangaKey: String, chapterKey: String) {
        downloaded += "$sourceId\u001f$mangaKey\u001f$chapterKey"
    }

    /** Null while anything is still pending (paused included), or when there's nothing to say. */
    fun queue(items: List<DownloadItem>): Finished? {
        val failed = items.filter { it.state == DownloadState.FAILED }.map { it.id }.toSet()
        // A retried item may fail again and counts again.
        val old = oldFailures?.intersect(failed) ?: failed
        oldFailures = old
        if (items.size > failed.size) return null
        val result = Finished(downloaded.size, (failed - old).size)
        downloaded.clear()
        oldFailures = failed
        return result.takeIf { it.downloaded > 0 || it.failed > 0 }
    }
}
