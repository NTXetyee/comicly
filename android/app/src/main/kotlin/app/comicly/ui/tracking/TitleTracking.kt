package app.comicly.ui.tracking

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.comicly.R
import app.comicly.core.TrackedTitle
import app.comicly.core.Tracker
import app.comicly.tracking.TrackerCalls
import app.comicly.ui.common.displayName

/** How a library title stands on the preferred tracker, for the title page. */
data class TitleTracking(
    val signedIn: Boolean = false,
    val preferred: Tracker = Tracker.ANI_LIST,
    val entry: TrackedTitle? = null,
    /** A change for it hasn't reached the tracker yet. */
    val sending: Boolean = false,
) {
    /** The entry, unless it was removed on the tracker. */
    val tracked: TrackedTitle? get() = entry?.takeIf { !it.removed }
}

suspend fun loadTitleTracking(calls: TrackerCalls, titleId: Long): TitleTracking {
    val preferred = calls.preferred()
    val signedIn = calls.account(preferred) != null
    val entry = calls.entry(titleId)
    val sending = entry != null && !entry.removed && calls.queue(entry.tracker).any { it.mediaId == entry.mediaId }
    return TitleTracking(signedIn, preferred, entry, sending)
}

/** The line under the title's details; null when there's no account to say anything about. */
@Composable
fun trackerLine(tracking: TitleTracking): String? {
    if (!tracking.signedIn) return null
    val entry = tracking.entry ?: return stringResource(R.string.title_tracker_not_on, tracking.preferred.displayName)
    val name = entry.tracker.displayName
    return when {
        entry.removed -> stringResource(R.string.title_tracker_removed, name)
        tracking.sending -> stringResource(R.string.title_tracker_waiting, name)
        entry.progress > 0u -> stringResource(R.string.title_tracker_synced, name, entry.progress.toInt())
        else -> stringResource(R.string.title_tracker_not_started, name)
    }
}
