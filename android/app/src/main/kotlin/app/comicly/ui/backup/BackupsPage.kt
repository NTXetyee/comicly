package app.comicly.ui.backup

import android.content.ActivityNotFoundException
import android.content.Context
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.backup.AutomaticBackups
import app.comicly.backup.BackupImport
import app.comicly.backup.ImportState
import app.comicly.backup.backupFolderName
import app.comicly.backup.isFromAnotherApp
import app.comicly.backup.keepBackupFolder
import app.comicly.core.BackupSettings
import app.comicly.core.UnsourcedTitle
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.browse.groupShape
import app.comicly.ui.common.CoreMessages
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.common.exportDestination
import app.comicly.ui.common.text
import app.comicly.ui.tracking.tracking
import java.util.Date

/** What the page can ask for, besides opening a backup. */
class BackupsActions(
    val save: () -> Unit = {},
    val automatic: (Boolean) -> Unit = {},
    val folder: () -> Unit = {},
    val find: () -> Unit = {},
    val send: () -> Unit = {},
    val open: (UnsourcedTitle) -> Unit = {},
)

/** T10 Settings › Backups & import. */
@Composable
fun BackupsPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current.applicationContext
    val calls = tracking().calls
    val automatic = AutomaticBackups.of(context, core)
    val importer = BackupImport.of(core)
    val vm = viewModel {
        importer.forgetFound()
        BackupsViewModel(core, calls, automatic)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val import by importer.state.collectAsStateWithLifecycle()
    val app = LocalAppNavigator.current
    val show = LocalShowMessage.current
    val none = stringResource(R.string.backup_no_picker)

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) vm.save(context.exportDestination(uri), context.cacheDir)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            context.keepBackupFolder(uri, automatic.store.uri)
            vm.setFolder(uri.toString(), context.backupFolderName(uri))
        }
    }
    fun ask(launch: () -> Unit) = try {
        launch()
    } catch (_: ActivityNotFoundException) {
        show(none)
    }
    val importActions = rememberImportActions(importer)
    LaunchedEffect(importer) {
        if (!importer.pickWhenShown) return@LaunchedEffect
        importer.pickWhenShown = false
        if (!importer.state.value.busy) importActions.pick()
    }
    BackupsContent(
        state = state,
        import = import,
        onBack = onBack,
        importActions = importActions,
        actions = BackupsActions(
            save = { ask { create.launch(vm.suggestedName()) } },
            automatic = vm::setAutomatic,
            folder = { ask { pickFolder.launch(null) } },
            find = { importer.findSources() },
            send = vm::send,
            open = { app.openTitle(it.sourceId, it.key) },
        ),
    )
}

@Composable
fun BackupsContent(state: BackupsUiState, import: ImportState, onBack: (() -> Unit)?, importActions: ImportActions, actions: BackupsActions) {
    val colors = MaterialTheme.colorScheme
    var allUnsourced by rememberSaveable { mutableStateOf(false) }
    var allToSend by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        containerColor = colors.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_backups)) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
            )
        },
    ) { padding ->
        // Lazy: thousands of titles may need a source after an import.
        LazyColumn(Modifier.fillMaxSize().padding(padding).testTag("backups"), contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp)) {
            item(key = "backup") { BackUp(state, actions) }
            item(key = "import") {
                SettingsGroup(header = stringResource(R.string.import_section)) { ImportPanel(import, importActions) }
            }
            // Also when the search found them all: that is its result.
            if (state.unsourced.isNotEmpty() || (import.found ?: 0) > 0) {
                titles("unsourced", state.unsourced, allUnsourced, { allUnsourced = true }, actions.open, showFrom = true) {
                    Unsourced(state.unsourced.size, import, actions.find)
                }
            }
            if (state.toSend.isNotEmpty() || state.sent != null) {
                titles("send", state.toSend, allToSend, { allToSend = true }, actions.open, showFrom = false) { ToSend(state, actions.send) }
            }
        }
    }
}

@Composable
private fun BackUp(state: BackupsUiState, actions: BackupsActions) {
    val context = LocalContext.current
    val settings = state.settings
    SettingsGroup(header = stringResource(R.string.backup_section)) {
        SettingsRow(
            title = stringResource(R.string.backup_now),
            subtitle = when {
                state.saving -> stringResource(R.string.backup_saving)
                state.savedTo != null -> stringResource(R.string.backup_saved_to, state.savedTo)
                else -> stringResource(R.string.backup_now_sub)
            },
            enabled = !state.saving,
            onClick = actions.save,
            modifier = Modifier.testTag("backup_now").semantics { liveRegion = LiveRegionMode.Polite },
        )
        state.saveError?.let { Problem(it.text()) }
        if (settings == null) return@SettingsGroup
        SwitchRow(
            title = stringResource(R.string.backup_automatic),
            subtitle = settings.automaticText(context),
            checked = settings.automatic,
            onCheckedChange = actions.automatic,
            modifier = Modifier.testTag("backup_automatic"),
        )
        if (settings.automatic) settings.lastError?.let { Problem(CoreMessages.translate(LocalResources.current, it)) }
        SettingsRow(
            title = stringResource(R.string.backup_folder),
            subtitle = state.folder ?: stringResource(R.string.backup_folder_none),
            enabled = settings.automatic,
            onClick = actions.folder,
            modifier = Modifier.testTag("backup_folder"),
        )
        if (settings.automatic && state.folderFailed) Problem(stringResource(R.string.backup_folder_failed, state.folder.orEmpty()))
    }
}

/** What went wrong, under the row it's about. */
@Composable
private fun Problem(text: String) =
    ErrorLine(text, Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 16.dp, vertical = 12.dp))

internal fun BackupSettings.automaticText(context: Context): String {
    val at = lastAt?.takeIf { automatic } ?: return context.getString(R.string.backup_automatic_sub)
    val millis = at * 1000
    val day = when {
        DateUtils.isToday(millis) -> context.getString(R.string.backup_today)
        DateUtils.isToday(millis + DateUtils.DAY_IN_MILLIS) -> context.getString(R.string.backup_yesterday)
        else -> longDate(at)
    }
    return context.getString(R.string.backup_automatic_last, day, DateFormat.getTimeFormat(context).format(Date(millis)))
}

@Composable
private fun Unsourced(count: Int, import: ImportState, onFind: () -> Unit) {
    val resources = LocalResources.current
    val hint = stringResource(R.string.unsourced_hint)
    val progress = import.progress
    val found = import.found
    CardHeader(
        title = if (count > 0) resources.counted(R.plurals.unsourced_header, count) else resources.counted(R.plurals.unsourced_found, found ?: 0),
        text = when {
            count == 0 -> null
            import.finding && progress != null -> progress.text(resources)
            import.finding -> stringResource(R.string.unsourced_finding)
            found == 0 -> "${stringResource(R.string.unsourced_none_found)} $hint"
            found != null -> "${resources.counted(R.plurals.unsourced_found, found)} $hint"
            else -> hint
        },
        error = import.findError?.text(),
        button = stringResource(R.string.unsourced_find).takeIf { count > 0 },
        enabled = !import.busy,
        tag = "find_sources",
        onClick = onFind,
    )
}

@Composable
private fun ToSend(state: BackupsUiState, onSend: () -> Unit) {
    val resources = LocalResources.current
    val left = state.toSend.size
    val sent = state.sent
    CardHeader(
        title = if (left > 0) resources.counted(R.plurals.send_header, left, state.tracker) else state.tracker,
        text = when {
            state.sending -> stringResource(R.string.send_sending)
            sent != null -> sentText(resources, sent, left, state.tracker)
            else -> stringResource(R.string.send_hint, state.tracker)
        },
        error = state.sendError?.text(),
        // What is left after Send needs the user's own choice: sending again would change nothing.
        button = stringResource(R.string.send_button).takeIf { left > 0 && sent == null },
        enabled = !state.sending,
        tag = "send_imported",
        onClick = onSend,
    )
}

@Composable
private fun CardHeader(title: String, text: String?, error: String?, button: String?, enabled: Boolean, tag: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        error?.let { ErrorLine(it) }
        if (button != null) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                FilledTonalButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(tag)) { Text(button) }
            }
        }
    }
}

private const val SHOWN = 5

/** A card with [header] on top and the titles it is about: a few, until the user asks for all. */
private fun LazyListScope.titles(
    name: String,
    titles: List<UnsourcedTitle>,
    all: Boolean,
    onAll: () -> Unit,
    onOpen: (UnsourcedTitle) -> Unit,
    showFrom: Boolean,
    header: @Composable () -> Unit,
) {
    val shown = if (all || titles.size <= SHOWN + 1) titles else titles.take(SHOWN)
    val more = titles.size - shown.size
    val count = 1 + shown.size + if (more > 0) 1 else 0

    @Composable
    fun Part(index: Int, content: @Composable () -> Unit) = Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = if (index == count - 1) 18.dp else 2.dp)
            .clip(groupShape(index, count))
            .background(MaterialTheme.colorScheme.surfaceContainer),
    ) { content() }

    item(key = "$name-header") { Part(0) { header() } }
    itemsIndexed(shown, key = { _, title -> "$name-${title.titleId}" }) { index, title ->
        Part(index + 1) {
            val from = title.from.ifEmpty { title.sourceId.takeUnless(::isFromAnotherApp).orEmpty() }
            SettingsRow(
                title = title.name,
                subtitle = if (showFrom && from.isNotEmpty()) stringResource(R.string.unsourced_from, from) else null,
                onClick = { onOpen(title) },
            )
        }
    }
    if (more > 0) {
        item(key = "$name-more") {
            Part(count - 1) {
                SettingsRow(title = stringResource(R.string.unsourced_show_all, "%,d".format(titles.size)), tint = true, onClick = onAll)
            }
        }
    }
}
