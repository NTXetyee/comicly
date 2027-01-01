package app.comicly.devicesync

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.backup.backupFolderName
import app.comicly.backup.keepBackupFolder
import app.comicly.core.DeviceSyncResult
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.backup.ErrorLine
import app.comicly.ui.backup.longDate
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoreMessages
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.UiText
import app.comicly.ui.common.text
import app.comicly.ui.settings.NameDialog
import java.util.Date
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class DeviceSyncViewModel(private val sync: DeviceSync) : ViewModel() {
    val state = sync.state

    // Goes on when the page is left.
    private val work = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        viewModelScope.launch { sync.load() }
    }

    private var signIn: Job? = null

    /** Asked again while Google's page is open: starts over. */
    fun signIn(done: String, open: (String) -> Unit, back: () -> Unit) {
        val before = signIn
        signIn = work.launch {
            before?.cancelAndJoin()
            // Nobody came back from the browser: then nothing may jump to the front either.
            val on = withTimeoutOrNull(15.minutes) { sync.signIn(done, open) } ?: return@launch
            back()
            if (on) sync.sync()
        }
    }

    fun pick(uri: String, name: String) {
        signIn?.cancel()
        work.launch { if (sync.turnOn(uri, name)) sync.sync() }
    }

    fun turnOff() {
        work.launch { sync.turnOff() }
    }

    fun syncNow() {
        work.launch { sync.sync() }
    }

    fun rename(name: String) {
        work.launch {
            sync.rename(name)
            sync.sync()
        }
    }
}

class DeviceSyncActions(
    val google: () -> Unit = {},
    val stop: () -> Unit = {},
    val folder: () -> Unit = {},
    val syncNow: () -> Unit = {},
    val rename: (String) -> Unit = {},
)

/** Settings › Sync between devices: sign in to Google or pick a folder, done. */
@Composable
fun DeviceSyncPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current.applicationContext
    val vm: DeviceSyncViewModel = viewModel { DeviceSyncViewModel(DeviceSyncs.of(context, core)) }
    val state by vm.state.collectAsStateWithLifecycle()
    val show = LocalShowMessage.current
    val none = stringResource(R.string.backup_no_picker)
    val done = stringResource(R.string.devsync_google_done)
    val activity = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.keepBackupFolder(uri, null)
            vm.pick(uri.toString(), context.sharedFolderName(uri, context.backupFolderName(uri)))
        }
    }
    val pick = {
        try {
            picker.launch(null)
        } catch (_: ActivityNotFoundException) {
            show(none)
        }
    }
    DeviceSyncContent(
        state,
        onBack,
        DeviceSyncActions(
            google = { vm.signIn(done, { url -> CustomTabsIntent.Builder().build().launchUrl(activity, url.toUri()) }, { activity.comeBack() }) },
            stop = vm::turnOff,
            folder = pick,
            syncNow = vm::syncNow,
            rename = vm::rename,
        ),
    )
}

@Composable
fun DeviceSyncContent(state: DeviceSyncState, onBack: (() -> Unit)?, actions: DeviceSyncActions) = PageScaffold(title = stringResource(R.string.settings_device_sync), onBack = onBack) {
    if (!state.loaded) return@PageScaffold
    val context = LocalContext.current
    val resources = LocalResources.current
    var naming by rememberSaveable { mutableStateOf(false) }
    if (!state.on) {
        // The ways to do it. Once on, the page shows the one in use.
        SettingsGroup(footer = stringResource(R.string.devsync_what)) {
            if (state.googleOffered) {
                SettingsRow(
                    title = stringResource(R.string.devsync_google),
                    subtitle = stringResource(if (state.signingIn) R.string.devsync_google_waiting else R.string.devsync_google_sub),
                    icon = R.drawable.ic_sync,
                    onClick = actions.google,
                    modifier = Modifier.testTag("devsync_google"),
                )
            }
            SettingsRow(
                title = stringResource(R.string.devsync_pick),
                subtitle = stringResource(R.string.devsync_pick_sub),
                icon = R.drawable.ic_folder,
                onClick = actions.folder,
                modifier = Modifier.testTag("devsync_pick"),
            )
            state.error?.let { Problem(it.text()) }
        }
        return@PageScaffold
    }
    SettingsGroup {
        SettingsRow(
            title = stringResource(R.string.devsync_status),
            subtitle = when {
                state.syncing -> stringResource(R.string.tracking_syncing)
                state.lastAt == null -> stringResource(R.string.devsync_never)
                else -> stringResource(R.string.devsync_last, whenText(context, state.lastAt), state.result?.let { brought(resources, it) }.orEmpty())
            },
            trailing = { AccentTextButton(stringResource(R.string.tracking_sync_now), actions.syncNow, Modifier.testTag("devsync_now"), enabled = !state.syncing) },
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!state.syncing && state.google?.signInAgain == true) {
            Problem(stringResource(R.string.devsync_google_again))
            SettingsRow(
                title = stringResource(R.string.devsync_google),
                subtitle = if (state.signingIn) stringResource(R.string.devsync_google_waiting) else null,
                onClick = actions.google,
                modifier = Modifier.testTag("devsync_google"),
            )
        } else if (!state.syncing) {
            state.error?.let {
                val text = it.text().trimEnd('.')
                // A folder that is gone needs the user; everything else passes.
                Problem(if (it == UiText.res(R.string.devsync_folder_gone)) "$text." else stringResource(R.string.devsync_again, text))
            }
            state.result?.problems?.takeIf { it.isNotEmpty() }?.let { all -> Problem(all.joinToString("\n") { CoreMessages.translate(resources, it) + "." }) }
        }
        if (state.google != null) {
            SettingsRow(title = "Google Drive", subtitle = state.google.name)
        } else {
            SettingsRow(title = stringResource(R.string.devsync_folder), subtitle = state.folder, onClick = actions.folder, modifier = Modifier.testTag("devsync_folder"))
        }
        SettingsRow(title = stringResource(R.string.devsync_name), subtitle = state.deviceName, onClick = { naming = true }, modifier = Modifier.testTag("devsync_name"))
    }
    SettingsGroup(
        header = stringResource(R.string.devsync_others),
        footer = if (state.others.isEmpty()) stringResource(if (state.google != null) R.string.devsync_no_others_google else R.string.devsync_no_others) else null,
    ) {
        state.others.forEach {
            SettingsRow(
                title = it.name.ifBlank { stringResource(R.string.devsync_unnamed) },
                subtitle = stringResource(R.string.devsync_heard, whenText(context, it.at)),
            )
        }
    }
    SettingsGroup {
        SettingsRow(
            title = stringResource(if (state.google != null) R.string.devsync_sign_out else R.string.devsync_stop),
            subtitle = stringResource(R.string.devsync_stop_sub),
            onClick = actions.stop,
            modifier = Modifier.testTag("devsync_stop"),
        )
    }
    if (naming) {
        NameDialog(
            title = stringResource(R.string.devsync_name),
            label = stringResource(R.string.devsync_name_label),
            initial = state.deviceName,
            confirmLabel = stringResource(R.string.save),
            error = null,
            onNameChange = {},
            onConfirm = {
                naming = false
                actions.rename(it)
            },
            onDismiss = { naming = false },
        )
    }
}

/** Out of the browser and back to this page. Android allows it: Google's page lies over Comicly's own screen. */
private fun Context.comeBack() {
    val open = packageManager.getLaunchIntentForPackage(packageName) ?: return
    runCatching { startActivity(open.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
}

@Composable
private fun Problem(text: String) =
    ErrorLine(text, Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp))

/** "today, 21:41" */
private fun whenText(context: Context, at: Long): String {
    val millis = at * 1000
    val time = DateFormat.getTimeFormat(context).format(Date(millis))
    return when {
        DateUtils.isToday(millis) -> context.getString(R.string.devsync_today, time)
        DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> context.getString(R.string.devsync_yesterday, time)
        else -> "${longDate(at)}, $time"
    }
}

/** " · 3 titles came in, 1 title removed": what the last round changed here. */
internal fun brought(resources: Resources, r: DeviceSyncResult): String {
    fun count(n: UInt) = resources.getQuantityString(R.plurals.titles_count, n.toInt(), n.toInt())
    val parts = buildList {
        if (r.titlesAdded > 0u) add(resources.getString(R.string.devsync_came, count(r.titlesAdded)))
        if (r.titlesRemoved > 0u) add(resources.getString(R.string.devsync_removed, count(r.titlesRemoved)))
        if (r.titlesRead > 0u) add(resources.getString(R.string.devsync_read, count(r.titlesRead)))
        if (r.sourcesAdded.isNotEmpty()) {
            val n = r.sourcesAdded.size
            add(resources.getString(R.string.devsync_added, resources.getQuantityString(R.plurals.sources_count, n, n)))
        }
    }
    return if (parts.isEmpty()) "" else parts.joinToString(", ", prefix = " · ")
}
