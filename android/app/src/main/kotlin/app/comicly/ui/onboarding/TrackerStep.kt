package app.comicly.ui.onboarding

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.Tracker
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.displayName
import app.comicly.ui.common.uiText
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.tracking.SyncProgressPanel
import app.comicly.ui.tracking.SyncProgressViewModel
import app.comicly.ui.tracking.TrackerBadge
import app.comicly.ui.tracking.rememberTrackerSignIn
import app.comicly.ui.tracking.tracking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * O2 Choose your tracker (optional). [onContinueLabel] renames the step's Continue once a tracker is
 * connected; [onConnected] adds the first sync to setup.
 */
@Composable
fun TrackerStep(onContinueLabel: (String?) -> Unit = {}, onConnected: () -> Unit = {}) {
    val tracking = tracking()
    val calls = tracking.calls
    val scope = rememberCoroutineScope()
    val show = LocalShowMessage.current
    val resources = LocalResources.current
    val signing by tracking.signIns.state.collectAsStateWithLifecycle()
    var choices by remember { mutableStateOf(emptyList<Tracker>()) }
    var accounts by remember { mutableStateOf(emptyMap<Tracker, String>()) }
    var preferred by remember { mutableStateOf<Tracker?>(null) }
    var picked by rememberSaveable { mutableStateOf<Tracker?>(null) }
    val chosen = picked ?: preferred
    val connected by rememberUpdatedState(onConnected)

    suspend fun load() {
        choices = calls.preferredChoices()
        accounts = choices.mapNotNull { t -> calls.account(t)?.let { t to it.name } }.toMap()
        preferred = calls.preferred()
    }

    /** The one picked and signed in becomes the preferred tracker. */
    suspend fun apply() {
        load()
        val tracker = picked ?: preferred ?: return
        if (tracker !in accounts) return
        if (tracker != preferred) {
            try {
                calls.setPreferred(tracker)
                tracking.sync.reset()
                preferred = tracker
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                show(e.uiText().resolve(resources))
                return
            }
        }
        connected()
    }

    LaunchedEffect(tracking, picked) { apply() }
    LaunchedEffect(tracking) { tracking.core.events.filter { it == CoreEvent.TrackersChanged }.collect { load() } }
    val signIn = rememberTrackerSignIn { tracker ->
        picked = tracker
        scope.launch { apply() }
    }

    val ready = chosen != null && chosen in accounts && chosen == preferred
    val label = if (ready) stringResource(R.string.ob_tracker_continue, chosen.displayName) else null
    LaunchedEffect(label) { onContinueLabel(label) }
    DisposableEffect(Unit) { onDispose { onContinueLabel(null) } }

    StepHeader(stringResource(R.string.ob_tracker_title), stringResource(R.string.ob_tracker_text))
    choices.forEach { tracker ->
        val account = accounts[tracker]
        TrackerChoice(
            tracker = tracker,
            text = account?.let { stringResource(R.string.tracking_signed_in, it) } ?: stringResource(tracker.how),
            selected = tracker == chosen,
            connected = account != null,
            signingIn = signing.busy == tracker,
            // Another choice waits until a running sign-in is done.
            enabled = signing.busy == null,
            onSelect = { picked = tracker },
            onConnect = {
                picked = tracker
                signIn(tracker)
            },
        )
    }
    Text(
        stringResource(R.string.ob_tracker_others),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

private val Tracker.how: Int
    get() = when (this) {
        Tracker.ANI_LIST -> R.string.ob_tracker_anilist
        Tracker.MY_ANIME_LIST -> R.string.ob_tracker_mal
        Tracker.KITSU -> R.string.ob_tracker_kitsu
        Tracker.MANGA_BAKA -> R.string.ob_tracker_mangabaka
        else -> R.string.ob_tracker_mu
    }

/** One tracker (md kit option card). The chosen one, while signed out, carries Connect. */
@Composable
private fun TrackerChoice(
    tracker: Tracker,
    text: String,
    selected: Boolean,
    connected: Boolean,
    signingIn: Boolean,
    enabled: Boolean,
    onSelect: () -> Unit,
    onConnect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(shape)
            .border(if (selected) 2.dp else 1.dp, if (selected) ComiclyTheme.colors.accentText else colors.outlineVariant, shape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
                .testTag("ob_tracker_${tracker.name}")
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TrackerBadge(tracker)
            Column(Modifier.weight(1f)) {
                Text(tracker.displayName, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            RadioButton(
                selected = selected,
                onClick = null,
                colors = RadioButtonDefaults.colors(selectedColor = ComiclyTheme.colors.accentText),
            )
        }
        if (selected && !connected) {
            val description = stringResource(R.string.tracking_connect_cd, tracker.displayName)
            FilledTonalButton(
                onClick = onConnect,
                enabled = !signingIn,
                modifier = Modifier
                    .padding(start = 76.dp, bottom = 12.dp)
                    .testTag("ob_connect")
                    .semantics { contentDescription = description },
            ) { Text(stringResource(if (signingIn) R.string.tracking_signing_in else R.string.tracking_connect)) }
        }
    }
}

/** O5 as setup's last step, after a tracker was connected. Leaving it keeps the work going. */
@Composable
fun FirstSyncStep(onContinueLabel: (String?) -> Unit) {
    val tracking = tracking()
    var tracker by remember { mutableStateOf<Tracker?>(null) }
    LaunchedEffect(tracking) { tracker = tracking.calls.preferred() }
    val shown = tracker ?: return
    val vm: SyncProgressViewModel = viewModel(key = "first-sync-$shown") { SyncProgressViewModel(tracking, shown, pull = true) }
    val state by vm.state.collectAsStateWithLifecycle()
    val label = stringResource(if (state.finished) R.string.progress_done else R.string.progress_background)
    LaunchedEffect(label) { onContinueLabel(label) }

    Text(
        stringResource(R.string.progress_title, shown.displayName),
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.padding(bottom = 8.dp),
    )
    SyncProgressPanel(state, shown)
}
