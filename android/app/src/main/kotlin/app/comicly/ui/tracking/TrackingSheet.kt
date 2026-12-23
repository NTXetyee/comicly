package app.comicly.ui.tracking

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.ManualTracker
import app.comicly.core.Tracker
import app.comicly.core.TrackerStatus
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.displayName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme
import java.util.UUID

/** M6 Tracking sheet of a library title: the preferred tracker, then the ones edited by hand. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrackingSheet(titleId: Long, onDismiss: () -> Unit) {
    val tracking = tracking()
    // A new one each time the sheet opens, so nothing typed last time comes back.
    val opened = rememberSaveable { UUID.randomUUID().toString() }
    val vm: TrackingSheetViewModel = viewModel(key = "tracking-$titleId-$opened") { TrackingSheetViewModel(tracking, titleId) }
    val state by vm.state.collectAsStateWithLifecycle()
    val signIn = rememberTrackerSignIn { vm.load() }

    LaunchedEffect(state.closed) { if (state.closed) onDismiss() }

    val manual = state.manual != null
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Back first leaves the other tracker's page, then closes the sheet.
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !manual),
    ) {
        BackHandler(enabled = manual, onBack = vm::closeManual)
        TrackingSheetContent(vm, onClose = onDismiss, onConnect = signIn)
    }
}

/** Apart from the sheet so tests can drive it: under Robolectric a text field in a window never idles. */
@Composable
internal fun TrackingSheetContent(vm: TrackingSheetViewModel, onClose: () -> Unit, onConnect: (Tracker) -> Unit) {
    val state by vm.state.collectAsStateWithLifecycle()
    val page = state.manual
    var stopping by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth()) {
        SheetHeader(state, onClose, vm::closeManual, vm::confirm)
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            state.error?.let {
                Text(
                    it.text(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            if (state.loading) {
                CircularProgressIndicator(
                    Modifier.align(Alignment.CenterHorizontally).padding(24.dp),
                    color = ComiclyTheme.colors.accentText,
                )
            } else if (page != null) {
                ManualContent(page, state, vm) { stopping = true }
            } else {
                PreferredContent(state, vm, onConnect) {
                    // Nothing is lost when only this device still keeps the entry.
                    if (state.removed) vm.stop(remove = false) else stopping = true
                }
                if (state.others.isNotEmpty()) Others(state.others, onConnect, vm::openManual)
            }
        }
    }

    if (stopping) {
        StopDialog(
            tracker = page?.tracker ?: state.preferred,
            preferred = page == null,
            onStop = { remove ->
                stopping = false
                vm.stop(remove)
            },
            onDismiss = { stopping = false },
        )
    }
}

@Composable
private fun SheetHeader(state: TrackingSheetState, onClose: () -> Unit, onBack: () -> Unit, onConfirm: () -> Unit) {
    val page = state.manual
    val title = when {
        page == null -> stringResource(R.string.sheet_title)
        page.entry == null -> stringResource(R.string.sheet_title_search, page.tracker.displayName)
        else -> page.tracker.displayName
    }
    // The button shows only where there is something to save or to pick.
    val button: Pair<Int, Boolean>? = when {
        state.loading -> null
        page != null -> if (page.entry != null) R.string.sheet_save to page.changed else R.string.sheet_track to (page.search.pick != null)
        state.entry != null -> if (state.signedIn && !state.removed) R.string.sheet_save to state.changed else null
        state.signedIn -> R.string.sheet_track to (state.search.pick != null)
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        IconButton(onClick = if (page == null) onClose else onBack, modifier = Modifier.testTag("sheet_close")) {
            Icon(
                painterResource(if (page == null) R.drawable.ic_close else R.drawable.ic_arrow_back),
                contentDescription = stringResource(if (page == null) R.string.sheet_close else R.string.back),
            )
        }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).semantics { heading() })
        if (button != null) {
            Button(onClick = onConfirm, enabled = button.second && !state.busy, modifier = Modifier.testTag("sheet_confirm")) {
                Text(stringResource(button.first))
            }
        }
    }
}

@Composable
private fun PreferredContent(state: TrackingSheetState, vm: TrackingSheetViewModel, onConnect: (Tracker) -> Unit, onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tracker = state.preferred
    val name = tracker.displayName
    val entry = state.entry
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(colors.surfaceContainer)
            .then(if (state.signedIn) Modifier.border(BorderStroke(1.dp, colors.primary), RoundedCornerShape(24.dp)) else Modifier)
            .padding(14.dp)
            .testTag("sheet_preferred"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TrackerBadge(tracker)
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
                Text(
                    if (state.signedIn) stringResource(R.string.sheet_preferred) else stringResource(R.string.sheet_connect_text, name),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                if (state.signedIn && entry != null && !entry.removed) SendLine(state.send)
            }
        }
        when {
            !state.signedIn -> Button(
                onClick = { onConnect(tracker) },
                modifier = Modifier.fillMaxWidth().testTag("sheet_connect"),
            ) { Text(stringResource(R.string.tracking_connect)) }
            entry == null -> Unit
            entry.removed -> {
                Text(stringResource(R.string.sheet_removed, name), style = MaterialTheme.typography.bodyMedium, color = colors.error)
                StopButton(state.busy, onStop)
            }
            else -> {
                EntryFields(
                    form = state.form,
                    tracker = tracker,
                    chapters = entry.chapters.toInt(),
                    scoreMax = state.scoreMax,
                    scoreStep = 1.0,
                    hasProgress = true,
                    onChange = vm::edit,
                )
                StopButton(state.busy, onStop)
            }
        }
    }
    if (state.searching) {
        Text(stringResource(R.string.sheet_not_on_list, name), style = MaterialTheme.typography.bodyMedium)
        Search(
            tracker = tracker,
            search = state.search,
            statuses = statusesFor(tracker),
            statusLabel = stringResource(R.string.sheet_status_on, name),
            vm = vm,
        )
    }
}

@Composable
private fun SendLine(send: SendState) {
    val accent = ComiclyTheme.colors.accentText
    val (icon, label, color) = when (send) {
        SendState.SYNCED -> Triple(R.drawable.ic_check, R.string.sheet_synced, accent)
        SendState.SENDING -> Triple(R.drawable.ic_sync, R.string.sheet_sending, accent)
        SendState.WAITING -> Triple(R.drawable.ic_schedule, R.string.sheet_waiting, ComiclyTheme.colors.warning)
    }
    Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(stringResource(label), style = MaterialTheme.typography.labelLarge, color = color, modifier = Modifier.testTag("sheet_send_state"))
    }
}

@Composable
private fun StopButton(busy: Boolean, onClick: () -> Unit) {
    AccentTextButton(
        stringResource(R.string.sheet_stop),
        onClick,
        enabled = !busy,
        modifier = Modifier.testTag("sheet_stop"),
    )
}

/** Status, chapters and score of an entry, for the preferred tracker and the others alike. */
@Composable
private fun EntryFields(
    form: EntryForm,
    tracker: Tracker,
    chapters: Int,
    scoreMax: Int,
    scoreStep: Double,
    hasProgress: Boolean,
    onChange: (EntryForm) -> Unit,
) {
    ChoiceField(
        label = stringResource(R.string.sheet_status),
        value = stringResource(form.status.labelRes),
        options = statusesFor(tracker).map { it to stringResource(it.labelRes) },
        onPick = { onChange(form.copy(status = it)) },
        modifier = Modifier.testTag("sheet_status"),
    )
    if (hasProgress) {
        NumberField(
            label = stringResource(R.string.sheet_chapters),
            value = form.progress,
            supporting = if (chapters > 0) stringResource(R.string.sheet_chapters_of, chapters) else null,
            step = 1.0,
            max = null,
            decimals = false,
            onChange = { onChange(form.copy(progress = it)) },
            tag = "sheet_chapters",
        )
    }
    NumberField(
        label = stringResource(R.string.sheet_score),
        value = form.score,
        supporting = stringResource(R.string.sheet_score_of, scoreMax, tracker.displayName),
        step = scoreStep,
        max = scoreMax,
        decimals = true,
        onChange = { onChange(form.copy(score = it)) },
        tag = "sheet_score",
    )
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    supporting: String?,
    step: Double,
    max: Int?,
    decimals: Boolean,
    onChange: (String) -> Unit,
    tag: String,
) {
    val accent = ComiclyTheme.colors.accentText
    val focus = LocalFocusManager.current
    fun stepped(by: Double) {
        val now = value.replace(',', '.').toDoubleOrNull() ?: 0.0
        onChange(scoreText((now + by).coerceIn(0.0, max?.toDouble() ?: Int.MAX_VALUE.toDouble())))
    }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = value,
            onValueChange = { typed ->
                if (typed.length <= 6 && typed.all { it.isDigit() || (decimals && (it == '.' || it == ',')) }) onChange(typed)
            },
            label = { Text(label) },
            supportingText = supporting?.let { { Text(it) } },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                keyboardType = if (decimals) KeyboardType.Decimal else KeyboardType.Number,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent),
            modifier = Modifier.weight(1f).testTag(tag),
        )
        val less = stringResource(R.string.sheet_less, label)
        val more = stringResource(R.string.sheet_more, label)
        IconButton(onClick = { stepped(-step) }, modifier = Modifier.padding(top = 8.dp).testTag("${tag}_less")) {
            Icon(painterResource(R.drawable.ic_remove), contentDescription = less)
        }
        IconButton(onClick = { stepped(step) }, modifier = Modifier.padding(top = 8.dp).testTag("${tag}_more")) {
            Icon(painterResource(R.drawable.ic_add), contentDescription = more)
        }
    }
}

/** A labelled value that opens a menu to change it. */
@Composable
private fun <T> ChoiceField(label: String, value: String, options: List<Pair<T, String>>, onPick: (T) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        Row(
            modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .border(1.dp, colors.outline, RoundedCornerShape(12.dp))
                .clickable(role = Role.DropdownList) { open = true }
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                Text(value, style = MaterialTheme.typography.bodyLarge)
            }
            Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (option, text) ->
                DropdownMenuItem(
                    text = { Text(text) },
                    onClick = {
                        open = false
                        onPick(option)
                    },
                )
            }
        }
    }
}

/** M8: the title found on a tracker. */
@Composable
private fun Search(tracker: Tracker, search: SearchState, statuses: List<TrackerStatus>, statusLabel: String, vm: TrackingSheetViewModel) {
    val colors = MaterialTheme.colorScheme
    val accent = ComiclyTheme.colors.accentText
    val focus = LocalFocusManager.current
    val name = tracker.displayName
    OutlinedTextField(
        value = search.query,
        onValueChange = vm::setQuery,
        singleLine = true,
        label = { Text(stringResource(R.string.sheet_search, name)) },
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
        trailingIcon = if (search.query.isEmpty()) {
            null
        } else {
            {
                IconButton(onClick = { vm.setQuery("") }) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.sheet_search_clear))
                }
            }
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(
            onSearch = {
                focus.clearFocus()
                vm.search()
            },
        ),
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent),
        modifier = Modifier.fillMaxWidth().testTag("sheet_search"),
    )
    if (search.searching) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), color = accent, strokeWidth = 2.dp)
            Text(stringResource(R.string.sheet_searching, name), style = MaterialTheme.typography.bodyMedium)
        }
    }
    search.message?.let {
        Text(it.text(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    if (search.results.isNotEmpty()) {
        Text(
            stringResource(R.string.sheet_results, name),
            style = MaterialTheme.typography.titleSmall,
            color = accent,
            modifier = Modifier.semantics { heading() },
        )
        Column(Modifier.clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            search.results.forEach { found ->
                ResultRow(found, selected = found.id == search.selected) {
                    focus.clearFocus()
                    vm.select(found.id)
                }
            }
        }
    }
    val automatic = stringResource(R.string.sync_status_automatic)
    ChoiceField(
        label = statusLabel,
        value = search.status?.let { stringResource(it.labelRes) } ?: automatic,
        options = listOf<Pair<TrackerStatus?, String>>(null to automatic) + statuses.map { it to stringResource(it.labelRes) },
        onPick = vm::setNewStatus,
        modifier = Modifier.testTag("sheet_new_status"),
    )
}

@Composable
private fun resultDetail(found: FoundTitle): String {
    val format = when (found.format) {
        "MANGA" -> stringResource(R.string.sync_format_manga)
        "ONE_SHOT" -> stringResource(R.string.sync_format_one_shot)
        "NOVEL" -> stringResource(R.string.sync_format_novel)
        else -> found.format.replace('_', ' ').lowercase().replaceFirstChar(Char::uppercase)
    }
    val chapters = if (found.chapters > 0) stringResource(R.string.sync_result_chapters, found.chapters) else null
    val onList = found.listStatus?.let { stringResource(R.string.sync_result_on_list, stringResource(it.labelRes), found.listProgress) }
    return listOfNotNull(format.takeIf { it.isNotEmpty() }, found.year?.toString(), chapters, onList).joinToString(" · ")
}

@Composable
private fun ResultRow(found: FoundTitle, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainer)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag("result_${found.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CoverImage("", found.coverUrl, Modifier.width(40.dp).heightIn(min = 56.dp, max = 56.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(found.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(resultDetail(found), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
        if (selected) {
            Icon(painterResource(R.drawable.ic_check_circle_fill), contentDescription = null, tint = ComiclyTheme.colors.accentText)
        }
    }
}

@Composable
private fun Others(others: List<ManualTracker>, onConnect: (Tracker) -> Unit, onOpen: (ManualTracker) -> Unit) {
    Text(
        stringResource(R.string.sheet_others),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 8.dp, top = 4.dp).semantics { heading() },
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        others.forEach { OtherTracker(it, onConnect, onOpen) }
    }
}

@Composable
private fun OtherTracker(info: ManualTracker, onConnect: (Tracker) -> Unit, onOpen: (ManualTracker) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = info.tracker.displayName
    // Without an account there is nothing to show or edit, only to connect.
    val entry = info.entry.takeIf { info.connected }
    val behind = if (entry != null) info.behind.toInt() else 0
    val line = when {
        !info.connected -> stringResource(R.string.tracking_not_connected)
        entry == null -> stringResource(R.string.sheet_not_tracked)
        info.hasProgress -> stringResource(R.string.sheet_manual_state, stringResource(entry.status.labelRes), entry.progress.toInt())
        else -> stringResource(R.string.sheet_manual_state_no_chapters, stringResource(entry.status.labelRes))
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(colors.surfaceContainer)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("sheet_${info.tracker.name}"),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            TrackerBadge(info.tracker)
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            val (label, description) = when {
                !info.connected -> R.string.tracking_connect to R.string.sheet_connect_cd
                entry == null -> R.string.sheet_track to R.string.sheet_track_cd
                else -> R.string.sheet_edit to R.string.sheet_edit_cd
            }
            val spoken = stringResource(description, name)
            val click = { if (info.connected) onOpen(info) else onConnect(info.tracker) }
            val modifier = Modifier.testTag("sheet_action_${info.tracker.name}").semantics { contentDescription = spoken }
            if (info.connected && entry == null) {
                FilledTonalButton(onClick = click, modifier = modifier) { Text(stringResource(label)) }
            } else {
                OutlinedButton(onClick = click, modifier = modifier) { Text(stringResource(label), color = colors.onSurface) }
            }
        }
        if (behind > 0) {
            Row(
                Modifier.padding(top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = ComiclyTheme.colors.warning, modifier = Modifier.size(16.dp))
                Text(
                    pluralStringResource(R.plurals.sheet_behind, behind, behind),
                    style = MaterialTheme.typography.bodySmall,
                    color = ComiclyTheme.colors.warning,
                )
            }
        }
    }
}

@Composable
private fun ColumnScope.ManualContent(page: ManualPage, state: TrackingSheetState, vm: TrackingSheetViewModel, onStop: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tracker = page.tracker
    page.note?.let { Text(it.text(), style = MaterialTheme.typography.bodyMedium, color = ComiclyTheme.colors.warning) }
    if (page.entry == null) {
        Search(tracker, page.search, statusesFor(tracker), stringResource(R.string.sheet_status_added), vm)
        Text(stringResource(R.string.sheet_add_note), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        TrackerBadge(tracker)
        Column(Modifier.weight(1f)) {
            Text(state.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(stringResource(R.string.sheet_manual_note), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
    val info = page.info
    EntryFields(
        form = page.form,
        tracker = tracker,
        chapters = page.entry.chapters.toInt(),
        scoreMax = info.scoreMax.toInt(),
        // Kitsu takes half points.
        scoreStep = if (tracker == Tracker.KITSU) 0.5 else 1.0,
        hasProgress = info.hasProgress,
        onChange = vm::edit,
    )
    if (info.hasProgress) {
        val local = info.localProgress.toInt()
        Text(
            if (local > 0) stringResource(R.string.sheet_local, local) else stringResource(R.string.sheet_local_none),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        if (local > 0 && page.form.progressValue != local) {
            AccentTextButton(
                stringResource(R.string.sheet_use_local, local),
                { vm.edit(page.form.copy(progress = local.toString())) },
                modifier = Modifier.testTag("sheet_use_local"),
            )
        }
    }
    Box(Modifier.align(Alignment.Start)) { StopButton(state.busy, onStop) }
}

/** Confirms stopping; removing from the tracker's list is offered, not assumed. */
@Composable
internal fun StopDialog(tracker: Tracker, preferred: Boolean, onStop: (remove: Boolean) -> Unit, onDismiss: () -> Unit) {
    var remove by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sheet_stop_title, tracker.displayName)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.sheet_stop_text))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .toggleable(value = remove, role = Role.Checkbox) { remove = it }
                        .testTag("stop_remove"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Checkbox(checked = remove, onCheckedChange = null)
                    Text(stringResource(R.string.sheet_stop_also, tracker.displayName), Modifier.weight(1f))
                }
                if (remove && preferred) Text(stringResource(R.string.sheet_stop_undo), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            AccentTextButton(stringResource(R.string.sheet_stop), { onStop(remove) }, modifier = Modifier.testTag("stop_confirm"))
        },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}
