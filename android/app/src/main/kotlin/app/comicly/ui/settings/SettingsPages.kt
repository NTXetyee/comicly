package app.comicly.ui.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.appupdate.AppUpdateState
import app.comicly.appupdate.UpdateRow
import app.comicly.appupdate.UpdateStep
import app.comicly.appupdate.rememberAppUpdates
import app.comicly.appupdate.rememberInstall
import app.comicly.core.CoverTapAction
import app.comicly.core.CoverTitle
import app.comicly.core.Folder
import app.comicly.core.Theme
import app.comicly.data.AppLanguage
import app.comicly.library.notificationsAllowed
import app.comicly.ui.LocalAppearance
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.RowIcon
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.common.shownName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.theme.isDark
import kotlinx.coroutines.launch

// ---------------------------------------------------------------------------------------------
// T2 · Appearance

@Composable
fun AppearancePage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val vm = LocalAppearance.current ?: viewModel { AppearanceViewModel(core) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val error by vm.error.collectAsStateWithLifecycle()
    val show = LocalShowMessage.current
    val errorText = error?.let { stringResource(it) }
    LaunchedEffect(errorText) {
        if (errorText != null) {
            show(errorText)
            vm.errorShown()
        }
    }

    PageScaffold(title = stringResource(R.string.settings_appearance), onBack = onBack) {
        val s = settings ?: return@PageScaffold
        val colors = MaterialTheme.colorScheme

        SettingsGroup(header = stringResource(R.string.appearance_theme)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(colors.surfaceContainer)
                    .padding(16.dp),
            ) {
                val options = listOf(
                    Theme.SYSTEM to R.string.theme_system,
                    Theme.LIGHT to R.string.theme_light,
                    Theme.DARK to R.string.theme_dark,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    options.forEachIndexed { index, (theme, label) ->
                        SegmentedButton(
                            selected = s.theme == theme,
                            onClick = { vm.setTheme(theme) },
                            shape = SegmentedButtonDefaults.itemShape(index, options.size),
                            colors = SegmentedButtonDefaults.colors(
                                activeContainerColor = colors.secondaryContainer,
                                activeContentColor = colors.onSecondaryContainer,
                            ),
                        ) { Text(stringResource(label), maxLines = 1) }
                    }
                }
            }
            // Only while the app is dark: light mode never uses it (W2).
            if (s.theme.isDark()) {
                SwitchRow(
                    title = stringResource(R.string.appearance_true_black),
                    subtitle = stringResource(R.string.appearance_true_black_sub),
                    checked = s.trueBlack,
                    onCheckedChange = vm::setTrueBlack,
                )
            }
            AccentPicker(s.accentColor, vm::setAccent)
        }

        SettingsGroup {
            val activity = LocalActivity.current
            val system = stringResource(R.string.language_system)
            val picked = activity?.let(AppLanguage::picked)
            MenuRow(
                title = stringResource(R.string.appearance_language),
                value = AppLanguage.choices.firstOrNull { it.first == picked }?.second ?: system,
                options = listOf(system) + AppLanguage.choices.map { it.second },
                onSelect = { name -> activity?.let { AppLanguage.pick(it, AppLanguage.choices.firstOrNull { c -> c.second == name }?.first) } },
            )
        }

        SettingsGroup(header = stringResource(R.string.appearance_grid)) {
            MenuRow(
                title = stringResource(R.string.appearance_columns_portrait),
                value = s.gridColumnsPortrait.toString(),
                options = (2..5).map { it.toString() },
                onSelect = { vm.setGridColumns(it.toInt()) },
            )
            MenuRow(
                title = stringResource(R.string.appearance_columns_landscape),
                value = s.gridColumnsLandscape.toString(),
                options = (2..10).map { it.toString() },
                onSelect = { vm.setGridColumnsLandscape(it.toInt()) },
            )
            val titleOptions = listOf(
                CoverTitle.ON_COVER to stringResource(R.string.cover_title_on_cover),
                CoverTitle.BELOW to stringResource(R.string.cover_title_below),
                CoverTitle.HIDDEN to stringResource(R.string.cover_title_hidden),
            )
            MenuRow(
                title = stringResource(R.string.appearance_cover_title),
                value = titleOptions.first { it.first == s.coverTitle }.second,
                options = titleOptions.map { it.second },
                onSelect = { label -> vm.update { it.copy(coverTitle = titleOptions.first { o -> o.second == label }.first) } },
            )
        }
    }
}

/** Row with a dropdown value (md kit .m-ldd). */
@Composable
fun MenuRow(title: String, value: String, options: List<String>, onSelect: (String) -> Unit, subtitle: String? = null, enabled: Boolean = true) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        SettingsRow(
            title = title,
            subtitle = subtitle,
            enabled = enabled,
            onClick = { open = true },
            trailing = {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                        .alpha(if (enabled) 1f else 0.45f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                    Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
                }
            },
            modifier = Modifier.semantics { contentDescription = "$title, $value" },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.align(Alignment.TopEnd)) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option) },
                    onClick = {
                        open = false
                        onSelect(option)
                    },
                    trailingIcon = if (option == value) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.selected)) }
                    } else {
                        null
                    },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// T3 · Library settings

@Composable
fun LibrarySettingsPage(onBack: (() -> Unit)?, onEditFolders: () -> Unit) {
    val core = LocalCoreGateway.current
    val vm: FoldersViewModel = viewModel { FoldersViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val appearance = LocalAppearance.current ?: viewModel { AppearanceViewModel(core) }
    val settings by appearance.settings.collectAsStateWithLifecycle()

    PageScaffold(title = stringResource(R.string.settings_library), onBack = onBack) {
        val s = settings ?: return@PageScaffold
        val set: ((app.comicly.core.AppSettings) -> app.comicly.core.AppSettings) -> Unit = appearance::update

        SettingsGroup(header = stringResource(R.string.libset_folders)) {
            SettingsRow(
                title = stringResource(R.string.libset_edit_folders),
                subtitle = stringResource(R.string.libset_folders_summary, state.trackerFolders.size, state.customFolders.size),
                icon = R.drawable.ic_folder,
                onClick = onEditFolders,
            )
            val ask = stringResource(R.string.libset_default_folder_value)
            val folders = (state.trackerFolders + state.customFolders).map { it.id to it.shownName() }
            MenuRow(
                title = stringResource(R.string.libset_default_folder),
                value = folders.firstOrNull { it.first == s.defaultFolderId }?.second ?: ask,
                options = listOf(ask) + folders.map { it.second },
                onSelect = { name -> set { it.copy(defaultFolderId = folders.firstOrNull { f -> f.second == name }?.first) } },
            )
            SwitchRow(stringResource(R.string.libset_show_all), checked = s.showAllFolder, onCheckedChange = { on -> set { it.copy(showAllFolder = on) } })
        }
        SettingsGroup(header = stringResource(R.string.libset_badges)) {
            SwitchRow(stringResource(R.string.libset_badge_unread), checked = s.badgeUnread, onCheckedChange = { on -> set { it.copy(badgeUnread = on) } })
            SwitchRow(stringResource(R.string.libset_badge_downloaded), checked = s.badgeDownloaded, onCheckedChange = { on -> set { it.copy(badgeDownloaded = on) } })
            SwitchRow(stringResource(R.string.libset_badge_tracker), checked = s.badgeTrackerStatus, onCheckedChange = { on -> set { it.copy(badgeTrackerStatus = on) } })
        }
        SettingsGroup(header = stringResource(R.string.libset_opening)) {
            val tapOptions = listOf(
                CoverTapAction.OPEN_DETAILS to stringResource(R.string.libset_tap_cover_value),
                CoverTapAction.RESUME_READING to stringResource(R.string.libset_tap_resume),
            )
            MenuRow(
                title = stringResource(R.string.libset_tap_cover),
                value = tapOptions.first { it.first == s.tapOnCover }.second,
                options = tapOptions.map { it.second },
                onSelect = { label -> set { it.copy(tapOnCover = tapOptions.first { o -> o.second == label }.first) } },
            )
            SwitchRow(
                stringResource(R.string.libset_resume_button),
                subtitle = stringResource(R.string.libset_resume_button_sub),
                checked = s.resumeButton,
                onCheckedChange = { on -> set { it.copy(resumeButton = on) } },
            )
        }
        // The switch shows what really happens: off while Android doesn't let Comicly notify.
        val context = LocalContext.current
        val show = LocalShowMessage.current
        var allowed by remember { mutableStateOf(notificationsAllowed(context)) }
        LifecycleResumeEffect(Unit) {
            allowed = notificationsAllowed(context)
            onPauseOrDispose {}
        }
        val blocked = stringResource(R.string.notifications_blocked)
        val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            allowed = notificationsAllowed(context)
            if (!allowed) show(blocked)
        }
        SettingsGroup(
            header = stringResource(R.string.libset_refresh),
            footer = stringResource(R.string.libset_refresh_pull_footer),
        ) {
            SwitchRow(
                stringResource(R.string.libset_refresh_open),
                subtitle = stringResource(R.string.libset_refresh_open_sub),
                checked = s.refreshOnAppOpen,
                onCheckedChange = { on -> set { it.copy(refreshOnAppOpen = on) } },
            )
            SwitchRow(
                stringResource(R.string.libset_new_chapter_notif),
                checked = s.notifyNewChapters && allowed,
                onCheckedChange = { on ->
                    set { it.copy(notifyNewChapters = on) }
                    if (on && !allowed) {
                        // Before Android 13 there is nothing to ask; only the app's switch in Android's settings.
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ask.launch(Manifest.permission.POST_NOTIFICATIONS) else show(blocked)
                    }
                },
            )
            SwitchRow(stringResource(R.string.libset_unmetered), checked = s.refreshWifiOnly, onCheckedChange = { on -> set { it.copy(refreshWifiOnly = on) } })
            SwitchRow(
                stringResource(R.string.libset_skip_completed),
                subtitle = stringResource(R.string.libset_skip_completed_sub),
                checked = s.refreshOngoingOnly,
                onCheckedChange = { on -> set { it.copy(refreshOngoingOnly = on) } },
            )
            SwitchRow(stringResource(R.string.libset_skip_not_started), checked = s.refreshSkipUnstarted, onCheckedChange = { on -> set { it.copy(refreshSkipUnstarted = on) } })
        }
    }
}

// ---------------------------------------------------------------------------------------------
// T3 › Edit folders

@Composable
fun EditFoldersPage(onBack: () -> Unit) {
    val core = LocalCoreGateway.current
    val vm: FoldersViewModel = viewModel { FoldersViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val show = LocalShowMessage.current
    val message = state.message?.let { stringResource(it) }
    LaunchedEffect(message) {
        if (message != null) {
            show(message)
            vm.messageShown()
        }
    }

    PageScaffold(title = stringResource(R.string.libset_edit_folders), onBack = onBack) {
        SettingsGroup(
            header = stringResource(R.string.folders_tracker),
            footer = stringResource(R.string.folders_tracker_footer),
        ) {
            val locked = stringResource(R.string.folders_locked_cd)
            state.trackerFolders.forEach { folder ->
                SettingsRow(
                    title = folder.shownName(),
                    value = folder.titleCount.toString(),
                    icon = R.drawable.ic_folder,
                    trailing = {
                        Icon(
                            painterResource(R.drawable.ic_lock),
                            contentDescription = locked,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                )
            }
        }
        SettingsGroup(
            header = stringResource(R.string.folders_custom),
            footer = stringResource(R.string.folders_custom_footer),
        ) {
            if (state.customFolders.isEmpty()) {
                SettingsRow(title = stringResource(R.string.folders_none), enabled = false)
            }
            ReorderableFolders(state.customFolders, vm::startRename, vm::startDelete, vm::reorder)
            SettingsRow(
                title = stringResource(R.string.folders_new),
                leading = { RowIcon(R.drawable.ic_create_new_folder) },
                tint = true,
                onClick = vm::startCreate,
            )
        }
    }

    when (val dialog = state.dialog) {
        null -> Unit
        FolderDialog.Create -> NameDialog(
            title = stringResource(R.string.folders_new),
            initial = "",
            confirmLabel = stringResource(R.string.create),
            error = state.dialogError?.let { stringResource(it) },
            onNameChange = { vm.clearDialogError() },
            onConfirm = vm::confirm,
            onDismiss = vm::dismissDialog,
        )
        is FolderDialog.Rename -> NameDialog(
            title = stringResource(R.string.folders_rename_title),
            initial = dialog.folder.name,
            confirmLabel = stringResource(R.string.save),
            error = state.dialogError?.let { stringResource(it) },
            onNameChange = { vm.clearDialogError() },
            onConfirm = vm::confirm,
            onDismiss = vm::dismissDialog,
        )
        is FolderDialog.Delete -> AlertDialog(
            onDismissRequest = vm::dismissDialog,
            icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null) },
            title = { Text(stringResource(R.string.folders_delete_title, dialog.folder.name)) },
            text = { Text(stringResource(R.string.folders_delete_text)) },
            confirmButton = {
                TextButton(onClick = { vm.confirm() }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { AccentTextButton(stringResource(R.string.cancel), vm::dismissDialog) },
        )
    }
}

/**
 * Custom folders in user order (L6). Drag the handle to reorder; TalkBack gets "Move up" /
 * "Move down" actions. The new order is sent to the core when the drag ends.
 */
@Composable
private fun ReorderableFolders(
    folders: List<Folder>,
    onRename: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
    onReorder: (List<Long>) -> Unit,
) {
    var order by remember(folders) { mutableStateOf(folders) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<Long, Int>() }
    val moveUp = stringResource(R.string.folders_move_up)
    val moveDown = stringResource(R.string.folders_move_down)

    fun move(from: Int, to: Int): List<Folder> = order.toMutableList().apply { add(to, removeAt(from)) }
    fun commit() {
        if (order.map { it.id } != folders.map { it.id }) onReorder(order.map { it.id })
    }

    order.forEachIndexed { index, folder ->
        val dragging = draggingId == folder.id
        val actions = buildList {
            if (index > 0) add(CustomAccessibilityAction(moveUp) { order = move(index, index - 1); commit(); true })
            if (index < order.lastIndex) add(CustomAccessibilityAction(moveDown) { order = move(index, index + 1); commit(); true })
        }
        CustomFolderRow(
            folder = folder,
            onRename = onRename,
            onDelete = onDelete,
            modifier = Modifier
                .onSizeChanged { heights[folder.id] = it.height }
                .zIndex(if (dragging) 1f else 0f)
                .graphicsLayer {
                    translationY = if (dragging) dragOffset else 0f
                    shadowElevation = if (dragging) 8f else 0f
                }
                .semantics { customActions = actions },
            handle = Modifier.pointerInput(folder.id) {
                detectDragGestures(
                    onDragStart = {
                        draggingId = folder.id
                        dragOffset = 0f
                    },
                    onDragEnd = {
                        draggingId = null
                        dragOffset = 0f
                        commit()
                    },
                    onDragCancel = {
                        draggingId = null
                        dragOffset = 0f
                        order = folders
                    },
                    onDrag = drag@{ change, amount ->
                        change.consume()
                        dragOffset += amount.y
                        val i = order.indexOfFirst { it.id == folder.id }
                        val h = (heights[folder.id] ?: return@drag).toFloat()
                        if (dragOffset > h / 2 && i < order.lastIndex) {
                            order = move(i, i + 1)
                            dragOffset -= h
                        } else if (dragOffset < -h / 2 && i > 0) {
                            order = move(i, i - 1)
                            dragOffset += h
                        }
                    },
                )
            },
        )
    }
}

@Composable
private fun CustomFolderRow(
    folder: Folder,
    onRename: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
    modifier: Modifier = Modifier,
    handle: Modifier = Modifier,
) {
    SettingsRow(
        title = folder.name,
        subtitle = folder.titleCount.toInt().let { pluralStringResource(R.plurals.folders_titles, it, it) },
        icon = R.drawable.ic_folder,
        onClick = { onRename(folder) },
        modifier = modifier,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onRename(folder) }) {
                    Icon(painterResource(R.drawable.ic_edit), contentDescription = stringResource(R.string.folders_rename_cd, folder.name))
                }
                IconButton(onClick = { onDelete(folder) }) {
                    Icon(
                        painterResource(R.drawable.ic_delete),
                        contentDescription = stringResource(R.string.folders_delete_cd, folder.name),
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
                Box(handle.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        painterResource(R.drawable.ic_drag_indicator),
                        contentDescription = stringResource(R.string.folders_reorder_cd, folder.name),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    )
}

@Composable
internal fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    error: String?,
    onNameChange: () -> Unit,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    label: String = stringResource(R.string.folders_name),
) {
    var name by rememberSaveable(initial) { mutableStateOf(initial) }
    val accent = ComiclyTheme.colors.accentText
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = {
                    name = it
                    onNameChange()
                },
                label = { Text(label) },
                singleLine = true,
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onConfirm(name) }),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accent,
                    focusedLabelColor = accent,
                    cursorColor = accent,
                ),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = { AccentTextButton(confirmLabel, { onConfirm(name) }) },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

// ---------------------------------------------------------------------------------------------
// T12 · About

private const val REPO_URL = "https://github.com/ntxetyee/comicly"

@Composable
fun AboutPage(onBack: (() -> Unit)?, onOpenLicenses: () -> Unit) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val show = LocalShowMessage.current
    val noBrowser = stringResource(R.string.about_no_browser)
    val open: (String) -> Unit = { url ->
        try {
            uriHandler.openUri(url)
        } catch (e: ActivityNotFoundException) {
            show(noBrowser)
        } catch (e: IllegalArgumentException) {
            show(noBrowser)
        }
    }
    val (versionName, versionCode) = remember(context) {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        (info.versionName ?: "") to PackageInfoCompat.getLongVersionCode(info).toInt()
    }
    val coreVersion = remember(core) { core.coreVersion }
    val updates = rememberAppUpdates()
    val update by updates.state.collectAsStateWithLifecycle()
    val install = rememberInstall(updates)
    val scope = rememberCoroutineScope()
    val appearance = LocalAppearance.current
    val settings = appearance?.settings?.collectAsStateWithLifecycle()?.value

    PageScaffold(title = stringResource(R.string.settings_about), onBack = onBack) {
        SettingsGroup {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(vertical = 24.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AppLogo()
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                Text(
                    stringResource(R.string.about_version, versionName, versionCode),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.about_core_version, coreVersion),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(R.string.about_license),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (update.supported) {
            UpdateSettings(
                state = update,
                automatic = settings?.checkForUpdates ?: true,
                onLook = { scope.launch { updates.look(asked = true) } },
                onInstall = install,
                onAutomatic = { on -> appearance?.update { it.copy(checkForUpdates = on) } },
            )
        }
        SettingsGroup {
            SettingsRow(
                title = stringResource(R.string.update_news),
                subtitle = stringResource(R.string.update_news_sub),
                icon = R.drawable.ic_info,
                onClick = { open(update.update?.pageUrl ?: "$REPO_URL/releases") },
            )
            SettingsRow(title = stringResource(R.string.about_source), icon = R.drawable.ic_code, onClick = { open(REPO_URL) })
        }
        SettingsGroup(header = stringResource(R.string.about_built_on)) {
            SettingsRow(title = "Aidoku", subtitle = stringResource(R.string.about_aidoku_sub), onClick = { open("https://aidoku.app") })
            SettingsRow(
                title = "Real-ESRGAN (animevideov3)",
                subtitle = stringResource(R.string.about_esrgan_sub),
                onClick = { open("https://github.com/xinntao/Real-ESRGAN") },
            )
            SettingsRow(title = "Anime4K", subtitle = stringResource(R.string.about_anime4k_sub), onClick = { open("https://github.com/bloc97/Anime4K") })
            SettingsRow(title = stringResource(R.string.settings_licenses), onClick = onOpenLicenses)
        }
    }
}

/** About's part for new versions: the update when there is one, otherwise the way to look for it. */
@Composable
fun UpdateSettings(state: AppUpdateState, automatic: Boolean, onLook: () -> Unit, onInstall: () -> Unit, onAutomatic: (Boolean) -> Unit, allowed: Boolean? = null) = SettingsGroup {
    if (state.update != null) {
        if (allowed == null) UpdateRow(state, onInstall) else UpdateRow(state, onInstall, allowed = allowed)
    } else {
        SettingsRow(
            title = stringResource(R.string.update_check),
            subtitle = when {
                state.step != UpdateStep.Idle -> stringResource(R.string.update_looking)
                state.error != null -> state.error.text()
                state.upToDate -> stringResource(R.string.update_none)
                else -> stringResource(R.string.update_where)
            },
            icon = R.drawable.ic_update,
            enabled = state.step == UpdateStep.Idle,
            onClick = onLook,
            modifier = Modifier.testTag("update_check").semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    SwitchRow(
        title = stringResource(R.string.update_auto),
        subtitle = stringResource(R.string.update_auto_sub),
        icon = R.drawable.ic_schedule,
        checked = automatic,
        onCheckedChange = onAutomatic,
        modifier = Modifier.testTag("update_auto"),
    )
}

/** App icon: lime squircle with the dark "C" arc and spark, drawn from theme tokens. */
@Composable
fun AppLogo(size: androidx.compose.ui.unit.Dp = 72.dp) {
    Box(
        Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.26f))
            .background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = stringResource(R.string.about_logo_cd),
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.requiredSize(size * 1.5f),
        )
    }
}
