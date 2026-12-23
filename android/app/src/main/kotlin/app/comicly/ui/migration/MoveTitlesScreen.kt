package app.comicly.ui.migration

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.common.languageName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme

/** M10 for several library titles at once. */
@Composable
fun MoveTitlesScreen(titleIds: List<Long>, onBack: () -> Unit) {
    val core = LocalCoreGateway.current
    val vm: MoveTitlesViewModel = viewModel(key = "move-${titleIds.joinToString()}") { MoveTitlesViewModel(core, titleIds) }
    val state by vm.state.collectAsStateWithLifecycle()
    val back: () -> Unit = {
        when (state.step) {
            MoveStep.REVIEW -> vm.backToPick()
            MoveStep.MOVING -> vm.stop()
            else -> onBack()
        }
    }
    BackHandler(enabled = state.step == MoveStep.REVIEW || state.step == MoveStep.MOVING, onBack = back)

    val colors = MaterialTheme.colorScheme
    Scaffold(
        containerColor = colors.surface,
        topBar = {
            TopAppBar(
                title = {
                    val count = state.rows.size.takeIf { it > 0 } ?: titleIds.size
                    Text(pluralStringResource(R.plurals.migration_heading, count, count), modifier = Modifier.semantics { heading() })
                },
                navigationIcon = {
                    // Not while moving: Stop is the way out then.
                    if (state.step != MoveStep.MOVING) {
                        IconButton(onClick = back) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
            )
        },
        bottomBar = { BottomAction(state, vm) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            // A readable width on tablets.
            val list = Modifier.widthIn(max = 720.dp).fillMaxWidth().testTag("move_titles")
            when {
                state.loading -> Unit
                state.step == MoveStep.PICK && state.sources.isEmpty() -> EmptyState(
                    icon = R.drawable.ic_swap_horiz,
                    title = stringResource(R.string.migration_no_sources_title),
                    text = stringResource(R.string.migration_no_sources_text),
                )
                else -> LazyColumn(list, contentPadding = PaddingValues(top = 8.dp, bottom = 8.dp)) {
                    state.error?.let { error ->
                        item { Text(error.text(), color = colors.error, modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp)) }
                    }
                    when (state.step) {
                        MoveStep.PICK -> pickStep(state, vm)
                        MoveStep.REVIEW, MoveStep.MOVING -> reviewStep(state, vm)
                        MoveStep.DONE -> summary(state)
                    }
                }
            }
        }
    }
    CorrectionSheet(state, vm)
}

private fun LazyListScope.pickStep(state: MoveTitlesUiState, vm: MoveTitlesViewModel) {
    item {
        Text(
            stringResource(R.string.migration_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 12.dp),
        )
    }
    item {
        SettingsGroup(header = stringResource(R.string.migration_move_to)) {
            state.sources.forEach { source ->
                val checked = source.id in state.targets
                val colors = MaterialTheme.colorScheme
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceContainer)
                        .toggleable(value = checked, role = Role.Checkbox) { vm.toggleTarget(source.id) }
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(checkedColor = colors.primary, checkmarkColor = colors.onPrimary),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(source.name, style = MaterialTheme.typography.bodyLarge)
                        source.languages.singleOrNull()?.let {
                            Text(languageName(it), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
    item {
        SettingsGroup(
            header = stringResource(R.string.migration_when_switching),
            footer = stringResource(R.string.migration_tracking_note_many),
        ) {
            SwitchRow(
                stringResource(R.string.migration_keep_read),
                state.keepRead,
                vm::setKeepRead,
                subtitle = stringResource(R.string.migration_keep_read_hint),
            )
            SwitchRow(stringResource(R.string.migration_keep_folders), state.keepFolders, vm::setKeepFolders)
            if (state.hasDownloads) {
                SwitchRow(stringResource(R.string.migration_delete_downloads), state.deleteDownloads, vm::setDeleteDownloads)
            }
        }
    }
}

private fun LazyListScope.reviewStep(state: MoveTitlesUiState, vm: MoveTitlesViewModel) {
    itemsIndexed(state.rows, key = { _, row -> row.titleId }) { index, row ->
        val choosable = state.step == MoveStep.REVIEW && row.search == Search.DONE
        TitleRow(
            row,
            index,
            state.rows.size,
            status = reviewStatus(row),
            onClick = if (choosable) ({ vm.correct(row.titleId) }) else null,
        )
    }
}

/** What the list says will happen to a title. */
@Composable
private fun reviewStatus(row: MoveRow): RowStatus {
    val pick = row.moved ?: row.choice
    val status = when {
        row.error != null -> RowStatus(row.error.text(), problem = true)
        row.search == Search.WAITING -> RowStatus(stringResource(R.string.migration_row_waiting))
        row.search == Search.RUNNING -> RowStatus(stringResource(R.string.migration_row_searching))
        row.moved != null -> RowStatus(stringResource(R.string.migration_outcome_moved, row.moved.sourceName), accent = true)
        pick != null -> RowStatus("${pick.match.title}\n${pick.detail()}", accent = true)
        row.skipped -> RowStatus(stringResource(R.string.migration_row_skipped))
        row.alreadyThere -> RowStatus(stringResource(R.string.migration_row_already, row.sourceName))
        row.candidates.isNotEmpty() -> RowStatus(stringResource(R.string.migration_row_unclear))
        else -> RowStatus(stringResource(R.string.migration_row_not_found))
    }
    // Only where it may be why nothing better was found.
    if (row.search != Search.DONE || pick != null || row.failedSources.isEmpty()) return status
    return status.copy(text = status.text + "\n" + stringResource(R.string.migration_search_failed, row.failedSources.joinToString(", ")))
}

private fun LazyListScope.summary(state: MoveTitlesUiState) {
    item {
        val moved = state.movedCount
        val target = state.rows.mapNotNull { it.moved?.sourceName }.distinct().singleOrNull()
        Text(
            if (target != null) {
                pluralStringResource(R.plurals.migration_moved_to, moved, moved, target)
            } else {
                pluralStringResource(R.plurals.migration_moved, moved, moved)
            },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .padding(start = 32.dp, end = 32.dp, bottom = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    val (moved, stayed) = state.rows.partition { it.moved != null }
    section(R.string.migration_not_moved, stayed) { row ->
        when {
            row.error != null -> RowStatus(row.error.text(), problem = true)
            row.choice != null -> RowStatus(stringResource(R.string.migration_outcome_stopped))
            row.skipped -> RowStatus(stringResource(R.string.migration_outcome_skipped))
            row.alreadyThere -> RowStatus(stringResource(R.string.migration_outcome_already, row.sourceName))
            row.failedSources.isNotEmpty() -> RowStatus(stringResource(R.string.migration_search_failed, row.failedSources.joinToString(", ")), problem = true)
            row.candidates.isNotEmpty() -> RowStatus(stringResource(R.string.migration_outcome_no_match))
            else -> RowStatus(stringResource(R.string.migration_outcome_not_found))
        }
    }
    section(R.string.migration_moved_header, moved) { row ->
        RowStatus(stringResource(R.string.migration_outcome_moved, row.moved?.sourceName.orEmpty()))
    }
}

private fun LazyListScope.section(title: Int, rows: List<MoveRow>, status: @Composable (MoveRow) -> RowStatus) {
    if (rows.isEmpty()) return
    item(key = "header-$title") {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = ComiclyTheme.colors.accentText,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp).semantics { heading() },
        )
    }
    itemsIndexed(rows, key = { _, row -> row.titleId }) { index, row ->
        TitleRow(row, index, rows.size, status(row), onClick = null)
    }
}

private data class RowStatus(val text: String, val accent: Boolean = false, val problem: Boolean = false)

/** One selected title, in a segmented card like the settings groups but built lazily. */
@Composable
private fun TitleRow(row: MoveRow, index: Int, count: Int, status: RowStatus, onClick: (() -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    val top = if (index == 0) 24.dp else 0.dp
    val bottom = if (index == count - 1) 24.dp else 0.dp
    Row(
        Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = if (index == count - 1) 18.dp else 2.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))
            .background(colors.surfaceContainer)
            .then(
                if (onClick != null) {
                    Modifier.clickable(onClickLabel = stringResource(R.string.migration_change_choice), role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {}
                },
            )
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SmallCover(row.sourceId, row.coverUrl)
        Column(Modifier.weight(1f)) {
            Text(row.name, style = MaterialTheme.typography.bodyLarge)
            // Not for a moved one: it isn't there any more.
            if (row.moved == null) Text(
                stringResource(R.string.migration_row_now, row.sourceName),
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Text(
                status.text,
                style = MaterialTheme.typography.bodyMedium,
                color = when {
                    status.problem -> colors.error
                    status.accent -> ComiclyTheme.colors.accentText
                    else -> colors.onSurfaceVariant
                },
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        // Says the row can be tapped.
        if (onClick != null) Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null, tint = colors.onSurfaceVariant)
    }
}

/** The one thing to do at each step, with progress above it. */
@Composable
private fun BottomAction(state: MoveTitlesUiState, vm: MoveTitlesViewModel) {
    if (state.loading || state.sources.isEmpty() || state.step == MoveStep.DONE) return
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer) {
        // On tablets nothing else keeps it clear of the system's bar at the bottom.
        Box(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
            contentAlignment = Alignment.Center,
        ) {
            Column(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                val note = when (state.step) {
                    MoveStep.PICK -> if (state.targets.isEmpty()) stringResource(R.string.migration_pick_source) else null
                    MoveStep.REVIEW -> when {
                        state.searching -> stringResource(R.string.migration_searching_count, state.searched + 1, state.rows.size)
                        state.toMove == 0 -> stringResource(R.string.migration_nothing_to_move)
                        else -> null
                    }
                    else -> if (state.stopping) {
                        stringResource(R.string.migration_stopping)
                    } else {
                        stringResource(R.string.migration_moving, (state.done + 1).coerceAtMost(state.total), state.total)
                    }
                }
                val progress = when {
                    state.searching -> state.searched.toFloat() / state.rows.size
                    state.step == MoveStep.MOVING -> state.done.toFloat() / state.total.coerceAtLeast(1)
                    else -> null
                }
                if (note != null) {
                    Text(
                        note,
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        color = ComiclyTheme.colors.accentText,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                    )
                }
                val button = Modifier.fillMaxWidth().testTag("move_action")
                when (state.step) {
                    MoveStep.PICK -> Button(onClick = vm::searchAll, enabled = state.targets.isNotEmpty() && state.rows.isNotEmpty(), modifier = button) {
                        Text(stringResource(R.string.migration_search))
                    }
                    MoveStep.REVIEW -> Button(onClick = vm::move, enabled = !state.searching && state.toMove > 0, modifier = button) {
                        Text(
                            if (state.toMove == 0) {
                                stringResource(R.string.migration_move_none)
                            } else {
                                pluralStringResource(R.plurals.migration_move, state.toMove, state.toMove)
                            },
                        )
                    }
                    else -> Button(onClick = vm::stop, enabled = !state.stopping, modifier = button) {
                        Text(stringResource(R.string.migration_stop))
                    }
                }
            }
        }
    }
}

/** Correcting one title: another match, another name to search, or leaving it where it is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CorrectionSheet(state: MoveTitlesUiState, vm: MoveTitlesViewModel) {
    val row = state.correcting ?: return
    val correction = state.correction ?: return
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = vm::closeCorrection, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().testTag("correction")) {
            Text(
                row.name,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
            )
            PillSearchField(
                value = correction.query,
                onValueChange = vm::setCorrectionQuery,
                placeholder = stringResource(R.string.migration_search_hint),
                onSearch = {
                    focus.clearFocus()
                    vm.searchCorrection()
                },
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                if (correction.searching) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), color = ComiclyTheme.colors.accentText)
                }
                if (row.failedSources.isNotEmpty() && !correction.searching) {
                    Text(
                        stringResource(R.string.migration_search_failed, row.failedSources.joinToString(", ")),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                    )
                }
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 24.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    row.candidates.forEach { candidate ->
                        CandidateRow(candidate, candidate.id == row.choice?.id, enabled = true, showChapters = false) {
                            vm.choose(candidate)
                        }
                    }
                    val stays = row.choice == null
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(if (stays) colors.secondaryContainer else colors.surfaceContainer)
                            .selectable(selected = stays, role = Role.RadioButton) { vm.choose(null) }
                            .heightIn(min = 56.dp)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.migration_dont_move), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        RadioButton(selected = stays, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = ComiclyTheme.colors.accentText))
                    }
                }
            }
        }
    }
}
