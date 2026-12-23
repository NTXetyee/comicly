package app.comicly.downloads

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow

/** A tapped notification asking for the Downloads screen, until the navigation has shown it. */
object DownloadsLink {
    const val EXTRA = "app.comicly.open"
    const val DOWNLOADS = "downloads"

    val requested = MutableStateFlow(false)

    fun handle(intent: Intent?) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (intent.getStringExtra(EXTRA) == DOWNLOADS) requested.value = true
    }

    fun consumed() {
        requested.value = false
    }
}
