package app.comicly.ui.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.SyncLogKind
import app.comicly.tracking.SyncState
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.displayName
import app.comicly.ui.theme.ComiclyTheme

/** L8 Sync center: what is waiting to be sent, and the log with undo. */
@Composable
fun SyncCenterScreen(onBack: () -> Unit, onLinkTitles: () -> Unit) {
    val tracking = tracking()
    val vm: SyncCenterViewModel = viewModel { SyncCenterViewModel(tracking) }
    val state by vm.state.collectAsStateWithLifecycle()
    val sync by tracking.sync.state.collectAsStateWithLifecycle()
    val signIn = rememberTrackerSignIn { vm.load() }
    MessageEffect(state.message, vm::messageShown)
    // Also on coming back from Link titles.
    LaunchedEffect(vm) { vm.load() }

    PageScaffold(title = stringResource(R.string.center_title), onBack = onBack) {
        // Nothing until it's known who is signed in.
        if (state.loading) return@PageScaffold
        val tracker = state.tracker
        val name = tracker.displayName
        val account = state.account
        val broken = account != null && (state.tokenLost || (sync.tracker == tracker && sync.signInNeeded))

        Hero(state, sync, broken, onSync = vm::syncNow, onConnect = { signIn(tracker) })
        if (account == null) return@PageScaffold

        val resources = LocalResources.current
        if (state.queue.isNotEmpty()) {
            SettingsGroup(
                header = stringResource(R.string.center_waiting_header),
                footer = stringResource(R.string.center_waiting_footer).takeUnless { broken },
            ) {
                state.queue.forEach { item ->
                    Entry(
                        title = queueTitle(resources, item),
                        detail = item.error ?: stringResource(R.string.center_waiting),
                        failed = item.error != null,
                        modifier = Modifier.testTag("queue_${item.id}"),
                    )
                }
            }
        }

        if (state.unlinked > 0 || state.removed > 0) {
            val unlinked = pluralStringResource(R.plurals.center_unlinked, state.unlinked, state.unlinked, name).takeIf { state.unlinked > 0 }
            val removed = pluralStringResource(R.plurals.center_removed, state.removed, state.removed, name).takeIf { state.removed > 0 }
            SettingsGroup(header = stringResource(R.string.center_attention)) {
                SettingsRow(
                    title = unlinked ?: removed.orEmpty(),
                    subtitle = removed.takeIf { unlinked != null },
                    leading = {
                        Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = ComiclyTheme.colors.warning)
                    },
                    trailing = { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) },
                    onClick = onLinkTitles,
                    modifier = Modifier.testTag("center_attention"),
                )
            }
        }

        val now = System.currentTimeMillis()
        SettingsGroup(header = stringResource(R.string.center_recent)) {
            if (state.log.isEmpty()) {
                Text(
                    stringResource(R.string.center_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            state.log.forEach { item ->
                val title = logTitle(resources, item)
                Entry(
                    title = title,
                    detail = logDetail(resources, item, now),
                    icon = when (item.kind) {
                        SyncLogKind.PROGRESS_SENT, SyncLogKind.STATUS_SENT, SyncLogKind.SCORE_SENT -> R.drawable.ic_arrow_upward
                        SyncLogKind.CREATED, SyncLogKind.ADDED -> R.drawable.ic_add
                        SyncLogKind.REMOVED, SyncLogKind.REMOVED_ON_TRACKER -> R.drawable.ic_delete
                        SyncLogKind.PROGRESS_PULLED, SyncLogKind.STATUS_PULLED -> R.drawable.ic_arrow_downward
                    },
                    modifier = Modifier.testTag("log_${item.id}"),
                    action = if (item.canUndo) {
                        {
                            val spoken = stringResource(R.string.center_undo_cd, title)
                            AccentTextButton(
                                stringResource(R.string.center_undo),
                                { vm.undo(item.id) },
                                enabled = state.undoing == null,
                                modifier = Modifier.testTag("undo_${item.id}").semantics { contentDescription = spoken },
                            )
                        }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

@Composable
private fun Hero(state: SyncCenterState, sync: SyncState, broken: Boolean, onSync: () -> Unit, onConnect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val resources = LocalResources.current
    val tracker = state.tracker
    val name = tracker.displayName
    val account = state.account
    val busy = sync.busy && sync.tracker == tracker
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 18.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainer)
            .padding(16.dp)
            .testTag("center_hero"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TrackerBadge(tracker, Modifier.size(52.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.tracking_preferred),
                    style = MaterialTheme.typography.labelMedium,
                    color = ComiclyTheme.colors.accentText,
                )
                Text(
                    stringResource(
                        when {
                            account == null -> R.string.center_not_connected
                            broken -> R.string.center_sign_in_again
                            state.queue.isNotEmpty() -> R.string.center_changes_waiting
                            else -> R.string.center_in_sync
                        },
                        name,
                    ),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() }.testTag("center_headline"),
                )
                val small = MaterialTheme.typography.bodyMedium
                if (account == null) {
                    Text(stringResource(R.string.center_connect_text, name), style = small, color = colors.onSurfaceVariant)
                } else {
                    val now = System.currentTimeMillis()
                    val pulled = sync.at?.takeIf { sync.tracker == tracker }
                    val parts = listOfNotNull(
                        if (broken) stringResource(R.string.center_stopped) else stringResource(R.string.tracking_signed_in, account.name),
                        pulled?.let { stringResource(R.string.center_pulled, ago(resources, it, now)) },
                        state.pushedAt?.let { stringResource(R.string.center_pushed, ago(resources, it, now)) },
                    )
                    Text(parts.joinToString(" · "), style = small, color = if (broken) colors.error else colors.onSurfaceVariant)
                    syncLine(sync, tracker)?.let { Text(it, style = small, color = colors.onSurfaceVariant) }
                }
            }
        }
        when {
            account == null || broken -> Button(onClick = onConnect, modifier = Modifier.testTag("center_connect")) {
                Text(stringResource(if (account == null) R.string.tracking_connect else R.string.tracking_sign_in_again))
            }
            else -> Button(onClick = onSync, enabled = !busy, modifier = Modifier.testTag("center_sync_now")) {
                if (busy) {
                    CircularProgressIndicator(Modifier.padding(end = 8.dp).size(16.dp), strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(R.drawable.ic_sync), contentDescription = null, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                }
                Text(stringResource(R.string.tracking_sync_now))
            }
        }
    }
}

/** A waiting or logged change; nothing on it is clamped, so an error reads in full. */
@Composable
private fun Entry(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    failed: Boolean = false,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(colors.surfaceContainer).padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = colors.onSurfaceVariant)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = if (failed) colors.error else colors.onSurfaceVariant)
        }
        action?.invoke()
    }
}
