package app.comicly.ui.migration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.common.languageName
import app.comicly.ui.common.text

/** M10 Change source for one title. [onMoved] gets the title's new source and key. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChangeSourceSheet(titleId: Long, onDismiss: () -> Unit, onMoved: (sourceId: String, key: String) -> Unit) {
    val core = LocalCoreGateway.current
    val vm: ChangeSourceViewModel = viewModel(key = "change-source-$titleId") { ChangeSourceViewModel(core, titleId) }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.start() }
    state.moved?.let { (sourceId, key) ->
        LaunchedEffect(sourceId, key) {
            vm.reset()
            onMoved(sourceId, key)
        }
    }
    // While it moves the sheet stays: the result must have somewhere to show.
    val moving by rememberUpdatedState(state.moving)
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !moving },
    )
    ModalBottomSheet(
        onDismissRequest = {
            if (!moving) {
                vm.reset()
                onDismiss()
            }
        },
        sheetState = sheet,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = !state.moving),
    ) {
        ChangeSourceContent(state, vm::setQuery, vm::submit, vm::select, vm::setKeepRead, vm::setKeepFolders, vm::setDeleteDownloads, vm::switch)
    }
}

@Composable
internal fun ChangeSourceContent(
    state: ChangeSourceUiState,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onSelect: (Candidate) -> Unit,
    onKeepRead: (Boolean) -> Unit,
    onKeepFolders: (Boolean) -> Unit,
    onDeleteDownloads: (Boolean) -> Unit,
    onSwitch: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().testTag("change_source")) {
        Text(
            stringResource(R.string.title_change_source),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
        )
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (state.currentName.isNotEmpty()) {
                SettingsGroup(header = stringResource(R.string.migration_reading_from)) {
                    val chapters = state.currentChapters
                    SettingsRow(
                        title = state.currentName,
                        subtitle = listOfNotNull(
                            state.currentLanguage?.let { languageName(it) },
                            chapters?.let { pluralStringResource(R.plurals.migration_chapters, it, it) },
                        ).joinToString(" · ").ifEmpty { null },
                        value = stringResource(R.string.migration_current),
                    )
                }
            }
            if (!state.noOtherSource && state.currentName.isNotEmpty()) {
                PillSearchField(
                    value = state.query,
                    onValueChange = onQuery,
                    placeholder = stringResource(R.string.migration_search_hint),
                    onSearch = {
                        focus.clearFocus()
                        onSearch()
                    },
                )
            }
            SearchStatus(state)
            if (state.candidates.isNotEmpty()) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    state.candidates.forEach { candidate ->
                        CandidateRow(candidate, candidate.id == state.selected, enabled = !state.moving) { onSelect(candidate) }
                    }
                }
            }
            if (!state.noOtherSource && state.currentName.isNotEmpty()) {
                SettingsGroup(
                    header = stringResource(R.string.migration_when_switching),
                    footer = stringResource(R.string.migration_tracking_note),
                ) {
                    SwitchRow(
                        stringResource(R.string.migration_keep_read),
                        state.keepRead,
                        onKeepRead,
                        subtitle = stringResource(R.string.migration_keep_read_hint),
                        enabled = !state.moving,
                    )
                    SwitchRow(stringResource(R.string.migration_keep_folders), state.keepFolders, onKeepFolders, enabled = !state.moving)
                    if (state.hasDownloads) {
                        SwitchRow(stringResource(R.string.migration_delete_downloads), state.deleteDownloads, onDeleteDownloads, enabled = !state.moving)
                    }
                }
            }
        }
        // Outside the scrolling part: always in reach, and a failure shows right above it.
        if (!state.noOtherSource && state.currentName.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp)) {
                state.error?.let {
                    Text(
                        it.text(),
                        color = colors.error,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (state.pick == null && state.candidates.isNotEmpty() && !state.searching) {
                    Text(
                        stringResource(R.string.migration_pick_first),
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                Button(onClick = onSwitch, enabled = state.canSwitch, modifier = Modifier.fillMaxWidth().testTag("switch_source")) {
                    Text(stringResource(if (state.moving) R.string.migration_switching else R.string.migration_switch))
                }
            }
        } else {
            state.error?.let { Text(it.text(), color = colors.error, modifier = Modifier.padding(24.dp)) }
        }
    }
}

/** Searching, what came of it, and which sources couldn't be asked. */
@Composable
private fun SearchStatus(state: ChangeSourceUiState) {
    val outcome = when {
        state.noOtherSource -> stringResource(R.string.migration_need_source)
        state.searching -> stringResource(R.string.migration_searching)
        state.currentName.isEmpty() -> return
        state.candidates.isEmpty() -> stringResource(R.string.migration_none_found)
        state.candidates.first().confident -> stringResource(R.string.migration_best_first)
        else -> stringResource(R.string.migration_no_clear_match)
    }
    val failed = state.failedSources.takeIf { it.isNotEmpty() && !state.searching }
        ?.let { stringResource(R.string.migration_search_failed, it.joinToString(", ")) }
    Row(
        Modifier.padding(start = 32.dp, end = 24.dp, bottom = 12.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.searching) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(
            listOfNotNull(outcome, failed).joinToString(" "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
