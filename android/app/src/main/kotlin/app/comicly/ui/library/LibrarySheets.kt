package app.comicly.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.triStateToggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.Folder
import app.comicly.ui.common.shownName
import app.comicly.ui.migration.NewFolderField
import app.comicly.ui.theme.ComiclyTheme

/** L3 "Display": grid or list, sort and filter. Changes show at once. */
@Composable
fun DisplaySheet(
    list: Boolean,
    options: LibraryViewOptions,
    onList: (Boolean) -> Unit,
    onOptions: (LibraryViewOptions) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(
                stringResource(R.string.library_display_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = 24.dp).semantics { heading() },
            )
            SheetHeader(R.string.library_layout)
            val colors = MaterialTheme.colorScheme
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                listOf(false to R.string.library_grid, true to R.string.library_list).forEachIndexed { index, (value, label) ->
                    SegmentedButton(
                        selected = list == value,
                        onClick = { onList(value) },
                        shape = SegmentedButtonDefaults.itemShape(index, 2),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = colors.secondaryContainer,
                            activeContentColor = colors.onSecondaryContainer,
                        ),
                    ) { Text(stringResource(label), maxLines = 1) }
                }
            }
            SheetHeader(R.string.library_sort)
            val sorts = listOf(
                LibrarySort.LAST_READ to R.string.library_sort_last_read,
                LibrarySort.TITLE to R.string.library_sort_title,
                LibrarySort.UNREAD_COUNT to R.string.library_sort_unread,
            )
            sorts.forEach { (sort, label) ->
                SheetRow(
                    label,
                    Modifier.selectable(selected = options.sort == sort, role = Role.RadioButton) { onOptions(options.copy(sort = sort)) },
                ) {
                    RadioButton(selected = options.sort == sort, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = ComiclyTheme.colors.accentText))
                }
            }
            SheetRow(
                R.string.library_sort_reverse,
                Modifier.toggleable(value = options.reversed, role = Role.Switch) { onOptions(options.copy(reversed = it)) },
            ) { Switch(checked = options.reversed, onCheckedChange = null) }
            SheetHeader(R.string.library_filter)
            SheetRow(
                R.string.library_filter_unread,
                Modifier.toggleable(value = options.onlyUnread, role = Role.Checkbox) { onOptions(options.copy(onlyUnread = it)) },
            ) { SheetCheckbox(options.onlyUnread) }
            SheetRow(
                R.string.library_filter_downloaded,
                Modifier.toggleable(value = options.onlyDownloaded, role = Role.Checkbox) { onOptions(options.copy(onlyDownloaded = it)) },
            ) { SheetCheckbox(options.onlyDownloaded) }
        }
    }
}

@Composable
private fun SheetCheckbox(checked: Boolean) {
    Checkbox(
        checked = checked,
        onCheckedChange = null,
        colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary, checkmarkColor = MaterialTheme.colorScheme.onPrimary),
    )
}

@Composable
private fun SheetHeader(title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = ComiclyTheme.colors.accentText,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun SheetRow(label: Int, modifier: Modifier, control: @Composable () -> Unit) {
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        control()
    }
}

/** Folders of the selected titles. */
@Composable
fun SelectionFolderSheet(
    choices: List<FolderChoice>,
    onToggle: (Long) -> Unit,
    onCreated: (Folder) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(
                stringResource(R.string.action_folders),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                val mixed = stringResource(R.string.folders_mixed)
                choices.forEach { choice ->
                    val state = when (choice.chosen) {
                        Membership.ALL -> ToggleableState.On
                        Membership.NONE -> ToggleableState.Off
                        Membership.SOME -> ToggleableState.Indeterminate
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .triStateToggleable(state = state, role = Role.Checkbox) { onToggle(choice.folder.id) }
                            .semantics { if (choice.chosen == Membership.SOME) stateDescription = mixed }
                            .heightIn(min = 48.dp)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TriStateCheckbox(
                            state = state,
                            onClick = null,
                            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary, checkmarkColor = MaterialTheme.colorScheme.onPrimary),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(choice.folder.shownName(), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            NewFolderField(onCreated)
            Button(onClick = onSave, modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 16.dp)) { Text(stringResource(R.string.save)) }
        }
    }
}
