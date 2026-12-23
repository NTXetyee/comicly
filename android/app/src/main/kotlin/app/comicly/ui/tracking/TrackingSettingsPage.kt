package app.comicly.ui.tracking

import android.content.ActivityNotFoundException
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.Tracker
import app.comicly.tracking.SyncState
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.displayName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date

/** T7 Settings › Tracking. */
@Composable
fun TrackingSettingsPage(onBack: (() -> Unit)?, onOpenSyncCenter: () -> Unit, onLinkTitles: () -> Unit) {
    val tracking = tracking()
    val vm: TrackingViewModel = viewModel { TrackingViewModel(tracking) }
    val state by vm.state.collectAsStateWithLifecycle()
    val sync by tracking.sync.state.collectAsStateWithLifecycle()
    val signing by tracking.signIns.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    LaunchedEffect(vm) { vm.reload() }

    // Counts up, so each showing of the first sync starts over; 0 while there's none.
    var progress by rememberSaveable { mutableIntStateOf(0) }
    var showProgress by rememberSaveable { mutableStateOf(false) }
    var pullFirst by rememberSaveable { mutableStateOf(false) }
    fun openProgress(pull: Boolean) {
        progress++
        pullFirst = pull
        showProgress = true
    }

    // What the next sign-in is for: a switch (T13), or the preferred tracker's first one.
    var switchingTo by rememberSaveable { mutableStateOf<Tracker?>(null) }
    var firstSignIn by rememberSaveable { mutableStateOf<Tracker?>(null) }
    val signIn = rememberTrackerSignIn { tracker ->
        if (tracker == switchingTo) {
            vm.switchTo(tracker)
        } else if (tracker == firstSignIn) {
            openProgress(pull = true)
        }
        switchingTo = null
        firstSignIn = null
    }
    fun connect(tracker: Tracker, first: Boolean = false) {
        switchingTo = null
        firstSignIn = tracker.takeIf { first }
        signIn(tracker)
    }

    LaunchedEffect(state.switched) {
        if (state.switched) {
            vm.switchShown()
            openProgress(pull = true)
        }
    }

    var picking by rememberSaveable { mutableStateOf(false) }
    var confirmSwitch by rememberSaveable { mutableStateOf<Tracker?>(null) }
    var signingOut by rememberSaveable { mutableStateOf<Tracker?>(null) }
    val backUp = rememberBackUp(vm, state.preferred)

    PageScaffold(title = stringResource(R.string.settings_tracking), onBack = onBack) {
        // Nothing until it's known who is signed in: a signed-out page must not flash first.
        if (state.loading) return@PageScaffold
        val preferred = state.preferred
        val account = state.account
        val broken = account != null && (preferred in state.tokenLost || (sync.tracker == preferred && sync.signInNeeded))

        PreferredCard(
            state = state,
            sync = sync,
            broken = broken,
            signingIn = signing.busy == preferred,
            onConnect = { connect(preferred, first = account == null) },
            onSync = vm::syncNow,
            onChange = { picking = true },
        )

        if (account != null) {
            SettingsGroup(footer = stringResource(R.string.tracking_info, preferred.displayName)) {
                SettingsRow(
                    title = stringResource(R.string.tracking_progress_row),
                    subtitle = stringResource(R.string.tracking_progress_row_sub),
                    onClick = { openProgress(pull = false) },
                )
                SettingsRow(
                    title = stringResource(R.string.tracking_link_titles),
                    subtitle = linkText(state, sync),
                    onClick = onLinkTitles,
                    modifier = Modifier.testTag("tracking_link_titles"),
                )
                SettingsRow(
                    title = stringResource(R.string.tracking_sync_center),
                    subtitle = queueText(state),
                    onClick = onOpenSyncCenter,
                    modifier = Modifier.testTag("tracking_sync_center"),
                )
                // Without a working sign-in the list can't be read, and there is nothing to sign out
                // of until it works again or another account replaces it.
                if (!broken) {
                    SettingsRow(
                        title = stringResource(R.string.tracking_backup),
                        subtitle = state.backupError?.let { stringResource(R.string.tracking_backup_failed, it.text()) }
                            ?: state.backup?.text()
                            ?: stringResource(R.string.tracking_backup_sub, preferred.displayName),
                        onClick = backUp,
                        modifier = Modifier.testTag("tracking_backup"),
                    )
                    SettingsRow(
                        title = stringResource(R.string.tracking_sign_out),
                        danger = true,
                        onClick = { signingOut = preferred },
                        modifier = Modifier.testTag("tracking_sign_out"),
                    )
                }
            }
        }

        SettingsGroup(
            header = stringResource(R.string.tracking_others),
            footer = stringResource(R.string.tracking_others_footer),
        ) {
            state.others.forEach { tracker ->
                OtherRow(
                    tracker = tracker,
                    name = state.accounts[tracker]?.name,
                    broken = tracker in state.tokenLost,
                    signingIn = signing.busy == tracker,
                    onConnect = { connect(tracker) },
                    onSignOut = { signingOut = tracker },
                )
            }
        }
    }

    if (picking) {
        PreferredPicker(
            state = state,
            onPick = {
                picking = false
                if (it != state.preferred) confirmSwitch = it
            },
            onDismiss = { picking = false },
        )
    }
    confirmSwitch?.let { to ->
        SwitchDialog(
            from = state.preferred,
            to = to,
            fromConnected = state.account != null,
            onConfirm = {
                confirmSwitch = null
                if (to in state.accounts && to !in state.tokenLost) {
                    vm.switchTo(to)
                } else {
                    switchingTo = to
                    firstSignIn = null
                    signIn(to)
                }
            },
            // Back goes to the list it came from; Cancel leaves altogether.
            onBack = {
                confirmSwitch = null
                picking = true
            },
            onCancel = { confirmSwitch = null },
        )
    }
    signingOut?.let { tracker ->
        AlertDialog(
            onDismissRequest = { signingOut = null },
            title = { Text(stringResource(R.string.tracking_sign_out_title, tracker.displayName)) },
            text = { Text(stringResource(R.string.tracking_sign_out_text, tracker.displayName)) },
            confirmButton = {
                AccentTextButton(
                    stringResource(R.string.tracking_sign_out),
                    {
                        signingOut = null
                        vm.signOut(tracker)
                    },
                    modifier = Modifier.testTag("confirm_sign_out"),
                )
            },
            dismissButton = { AccentTextButton(stringResource(R.string.cancel), { signingOut = null }) },
        )
    }
    state.switchError?.let { error ->
        AlertDialog(
            onDismissRequest = vm::switchErrorShown,
            title = { Text(stringResource(R.string.tracking_still_on, state.preferred.displayName)) },
            text = { Text(error.text()) },
            confirmButton = { AccentTextButton(stringResource(R.string.tracking_ok), vm::switchErrorShown) },
        )
    }
    if (showProgress) {
        SyncProgressSheet(showing = progress, tracker = state.preferred, pull = pullFirst, onClose = { showProgress = false })
    }
}

@Composable
private fun PreferredCard(
    state: TrackingUiState,
    sync: SyncState,
    broken: Boolean,
    signingIn: Boolean,
    onConnect: () -> Unit,
    onSync: () -> Unit,
    onChange: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val tracker = state.preferred
    val account = state.account
    val busy = sync.busy && sync.tracker == tracker
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 18.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainer)
            .padding(16.dp)
            .testTag("preferred_card"),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Top) {
            TrackerBadge(tracker, Modifier.size(52.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.tracking_preferred),
                    style = MaterialTheme.typography.labelMedium,
                    color = ComiclyTheme.colors.accentText,
                )
                Text(tracker.displayName, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                val muted = colors.onSurfaceVariant
                val small = MaterialTheme.typography.bodyMedium
                when {
                    account == null -> Text(stringResource(R.string.tracking_not_connected), style = small, color = muted)
                    broken -> Text(stringResource(R.string.tracking_stopped, account.name), style = small, color = colors.error)
                    else -> {
                        Text(stringResource(R.string.tracking_signed_in, account.name), style = small, color = muted)
                        Text(
                            pluralStringResource(R.plurals.tracking_titles_listed, state.listed, state.listed, tracker.displayName),
                            style = small,
                            color = muted,
                        )
                    }
                }
                if (account != null) {
                    syncLine(sync, tracker)?.let { Text(it, style = small, color = muted) }
                }
                if (account != null && !broken) {
                    account.expiresAt?.let {
                        val date = DateFormat.getDateInstance(DateFormat.MEDIUM, LocalConfiguration.current.locales[0])
                            .format(Date(it * 1000))
                        Text(stringResource(R.string.tracking_valid_until, date), style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val connectLabel = stringResource(if (account == null) R.string.tracking_connect else R.string.tracking_sign_in_again)
            when {
                signingIn -> FilledTonalButton(onClick = {}, enabled = false) { Text(stringResource(R.string.tracking_signing_in)) }
                account == null || broken -> Button(onClick = onConnect, modifier = Modifier.testTag("connect_preferred")) {
                    Text(connectLabel)
                }
                else -> FilledTonalButton(onClick = onSync, enabled = !busy, modifier = Modifier.testTag("sync_now")) {
                    if (busy) {
                        CircularProgressIndicator(
                            Modifier.padding(end = 8.dp).size(16.dp),
                            color = ComiclyTheme.colors.accentText,
                            strokeWidth = 2.dp,
                        )
                    }
                    Text(stringResource(R.string.tracking_sync_now))
                }
            }
            val change = stringResource(R.string.tracking_change_cd)
            OutlinedButton(
                onClick = onChange,
                modifier = Modifier.testTag("change_preferred").semantics { contentDescription = change },
            ) { Text(stringResource(R.string.tracking_change), color = colors.onSurface) }
        }
    }
}

@Composable
private fun OtherRow(
    tracker: Tracker,
    name: String?,
    broken: Boolean,
    signingIn: Boolean,
    onConnect: () -> Unit,
    onSignOut: () -> Unit,
) {
    val connected = name != null
    val subtitle = when {
        signingIn -> stringResource(R.string.tracking_signing_in)
        name == null -> stringResource(R.string.tracking_not_connected)
        broken -> stringResource(R.string.tracking_stopped, name)
        else -> stringResource(R.string.tracking_signed_in, name)
    }
    val label = when {
        !connected -> R.string.tracking_connect
        broken -> R.string.tracking_sign_in_again
        else -> R.string.tracking_sign_out
    }
    val description = stringResource(
        when {
            !connected -> R.string.tracking_connect_cd
            broken -> R.string.tracking_sign_in_again_cd
            else -> R.string.tracking_sign_out_cd
        },
        tracker.displayName,
    )
    SettingsRow(
        title = tracker.displayName,
        subtitle = subtitle,
        modifier = Modifier.testTag("tracker_${tracker.name}"),
        trailing = {
            AccentTextButton(
                stringResource(label),
                if (connected && !broken) onSignOut else onConnect,
                enabled = !signingIn,
                modifier = Modifier.testTag("tracker_action_${tracker.name}").semantics { contentDescription = description },
            )
        },
    )
}

@Composable
private fun linkText(state: TrackingUiState, sync: SyncState): String {
    val name = state.preferred.displayName
    val matching = sync.matching?.takeIf { it.done < it.total }
    if (matching != null) {
        return stringResource(R.string.tracking_matching, name, matching.done.toInt(), matching.total.toInt(), matching.linked.toInt())
    }
    return when {
        state.unlinked > 0 && state.removed > 0 -> stringResource(R.string.tracking_link_both, state.unlinked, state.removed, name)
        state.unlinked > 0 -> pluralStringResource(R.plurals.tracking_link_unlinked, state.unlinked, state.unlinked, name)
        state.removed > 0 -> pluralStringResource(R.plurals.tracking_link_removed, state.removed, state.removed, name)
        state.listed == 0 -> stringResource(R.string.tracking_link_nothing, name)
        else -> stringResource(R.string.tracking_link_all, name)
    }
}

@Composable
private fun queueText(state: TrackingUiState): String {
    if (state.queued == 0) return stringResource(R.string.tracking_queue_empty)
    val waiting = pluralStringResource(R.plurals.tracking_queue, state.queued, state.queued)
    return state.queueError?.let { stringResource(R.string.tracking_queue_why, waiting, it) } ?: waiting
}

/** T13's list. A tap chooses; the current one just closes it. */
@Composable
internal fun PreferredPicker(state: TrackingUiState, onPick: (Tracker) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tracking_preferred)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.tracking_picker_text),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                state.choices.forEach { tracker ->
                    val current = tracker == state.preferred
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .selectable(selected = current, role = Role.RadioButton) { onPick(tracker) }
                            .padding(vertical = 10.dp)
                            .testTag("choice_${tracker.name}"),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = current,
                            onClick = null,
                            colors = RadioButtonDefaults.colors(selectedColor = ComiclyTheme.colors.accentText),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                tracker.displayName,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                stringResource(
                                    when {
                                        current -> R.string.tracking_choice_current
                                        tracker in state.accounts && tracker !in state.tokenLost -> R.string.tracking_choice_connected
                                        else -> R.string.tracking_choice_disconnected
                                    },
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

@Composable
internal fun SwitchDialog(
    from: Tracker,
    to: Tracker,
    fromConnected: Boolean,
    onConfirm: () -> Unit,
    onBack: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(stringResource(R.string.tracking_switch_title, to.displayName)) },
        text = {
            Text(
                if (fromConnected) {
                    stringResource(R.string.tracking_switch_text, to.displayName, from.displayName)
                } else {
                    stringResource(R.string.tracking_switch_text_unconnected, to.displayName)
                },
            )
        },
        confirmButton = {
            Button(onClick = onConfirm, modifier = Modifier.testTag("confirm_switch")) {
                Text(stringResource(R.string.tracking_switch_button, to.displayName))
            }
        },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onCancel) },
    )
}

/** The system's save dialog, then the list as JSON into the chosen file. */
@Composable
private fun rememberBackUp(vm: TrackingViewModel, preferred: Tracker): () -> Unit {
    val context = LocalContext.current.applicationContext
    val show = app.comicly.ui.LocalShowMessage.current
    val noPicker = stringResource(R.string.tracking_backup_no_picker)
    val name = stringResource(R.string.tracking_backup_file, preferred.displayName, LocalDate.now().toString())
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        vm.backUp(
            name = uri.displayName(context) ?: name,
            write = { json ->
                withContext(Dispatchers.IO) {
                    checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(json.toByteArray()) }
                }
            },
            discard = { withContext(Dispatchers.IO) { DocumentsContract.deleteDocument(context.contentResolver, uri) } },
        )
    }
    return {
        try {
            launcher.launch(name)
        } catch (e: ActivityNotFoundException) {
            show(noPicker)
        }
    }
}

/** The name the user gave the file. */
private fun Uri.displayName(context: android.content.Context): String? = runCatching {
    context.contentResolver.query(this, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull()
