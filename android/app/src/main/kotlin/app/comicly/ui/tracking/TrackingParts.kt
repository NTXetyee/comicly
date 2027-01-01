package app.comicly.ui.tracking

import android.content.res.Resources
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.ComiclyApplication
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.Tracker
import app.comicly.core.TrackerAccount
import app.comicly.tracking.SyncState
import app.comicly.tracking.Tracking
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.CoreMessages
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.displayName
import java.util.Date
import kotlinx.coroutines.flow.filter

/** Set by tests; the app's own services are found without it. */
val LocalTracking = staticCompositionLocalOf<Tracking?> { null }

@Composable
fun tracking(): Tracking {
    LocalTracking.current?.let { return it }
    val core = LocalCoreGateway.current
    val context = LocalContext.current.applicationContext
    return remember(core) {
        (context as? ComiclyApplication)?.tracking?.takeIf { it.core === core } ?: Tracking(context, core)
    }
}

/** Short letters for a tracker, where the mockups show its badge. */
private val Tracker.monogram: String
    get() = when (this) {
        Tracker.ANI_LIST -> "AL"
        Tracker.MY_ANIME_LIST -> "MAL"
        Tracker.KITSU -> "K"
        Tracker.MANGA_UPDATES -> "MU"
        Tracker.MANGA_BAKA -> "MB"
        else -> ""
    }

@Composable
fun TrackerBadge(tracker: Tracker, modifier: Modifier = Modifier) {
    Box(
        modifier
            .widthIn(min = 44.dp)
            .heightIn(min = 44.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(12.dp))
            .padding(horizontal = 4.dp)
            // The tracker's name is always next to it.
            .clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(tracker.monogram, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

/** "Synced at 18:32: 1 sent", why the last sync didn't finish, or null before the first. */
@Composable
fun syncLine(state: SyncState, tracker: Tracker): String? {
    if (state.tracker != tracker) return null
    if (state.busy) return stringResource(R.string.tracking_syncing)
    val context = LocalContext.current
    val resources = LocalResources.current
    state.error?.let { return stringResource(R.string.tracking_sync_failed, it.resolve(resources)) }
    val result = state.result ?: return null
    val time = DateFormat.getTimeFormat(context).format(Date(state.at ?: return null))
    return describeSync(resources, result, time, tracker)
}

fun describeSync(res: Resources, r: app.comicly.core.TrackerSyncResult, time: String, tracker: Tracker): String {
    val parts = listOfNotNull(
        r.added.toInt().takeIf { it > 0 }?.let { res.getString(R.string.tracking_synced_new, it) },
        r.updated.toInt().takeIf { it > 0 }?.let { res.getString(R.string.tracking_synced_updated, it) },
        r.sent.toInt().takeIf { it > 0 }?.let { res.getString(R.string.tracking_synced_sent, it) },
        r.flagged.toInt().takeIf { it > 0 }?.let { res.getString(R.string.tracking_synced_removed, it, tracker.displayName) },
    )
    var text = if (parts.isEmpty()) {
        res.getString(R.string.tracking_synced, time)
    } else {
        res.getString(R.string.tracking_synced_parts, time, parts.joinToString(", "))
    }
    val queued = r.queued.toInt()
    if (queued > 0) {
        val why = r.queueError?.let { CoreMessages.translate(res, it) }
        text += " " + if (why != null) {
            res.getString(R.string.tracking_synced_waiting_why, queued, why.trimEnd('.'))
        } else {
            res.getString(R.string.tracking_synced_waiting, queued)
        }
    }
    return text
}

/** The Settings root's card for Tracking: the preferred tracker and whether it is signed in. */
@Composable
fun TrackerSettingsCard(selected: Boolean, onClick: () -> Unit) {
    val tracking = tracking()
    val sync by tracking.sync.state.collectAsStateWithLifecycle()
    val account by produceState<Pair<Tracker, TrackerAccount>?>(null, tracking, sync.tracker, sync.busy) {
        suspend fun load() {
            value = runCatching {
                val tracker = tracking.calls.preferred()
                tracking.calls.account(tracker)?.let { tracker to it }
            }.getOrNull()
        }
        load()
        tracking.core.events.filter { it == CoreEvent.TrackersChanged }.collect { load() }
    }
    val signedIn = account
    SettingsGroup {
        if (signedIn == null) {
            SettingsRow(
                title = stringResource(R.string.settings_tracker_none),
                subtitle = stringResource(R.string.settings_tracker_none_sub),
                icon = R.drawable.ic_sync,
                selected = selected,
                onClick = onClick,
            )
        } else {
            val (tracker, who) = signedIn
            SettingsRow(
                title = tracker.displayName,
                subtitle = stringResource(
                    R.string.tracking_card,
                    if (sync.tracker == tracker && sync.signInNeeded) {
                        stringResource(R.string.tracking_stopped, who.name)
                    } else {
                        stringResource(R.string.tracking_signed_in, who.name)
                    },
                ),
                leading = { TrackerBadge(tracker) },
                selected = selected,
                onClick = onClick,
            )
        }
    }
}
