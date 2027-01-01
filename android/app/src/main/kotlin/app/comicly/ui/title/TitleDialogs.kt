package app.comicly.ui.title

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.comicly.R
import app.comicly.core.Folder
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.shownName
import app.comicly.ui.common.text
import app.comicly.ui.migration.NewFolderField
import app.comicly.ui.theme.ComiclyTheme

/** Folder picker sheet (M9): choose folders, then Add / Save. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FolderPicker(
    folders: List<Folder>,
    initial: Set<Long>,
    inLibrary: Boolean,
    onConfirm: (Set<Long>) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember(initial) { mutableStateOf(initial) }
    // Fully open: the new-folder field at the bottom must be in reach.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(
                stringResource(if (inLibrary) R.string.title_edit_folders else R.string.title_pick_folders),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.title_pick_folders_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                folders.forEach { folder ->
                    val checked = folder.id in picked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = checked, role = Role.Checkbox) { on -> picked = if (on) picked + folder.id else picked - folder.id }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary, checkmarkColor = MaterialTheme.colorScheme.onPrimary),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(folder.shownName(), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            NewFolderField(onCreated = { picked = picked + it.id })
            Button(
                onClick = { onConfirm(picked) },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("folder_confirm"),
            ) { Text(stringResource(if (inLibrary) R.string.save else R.string.title_add)) }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
internal fun RemoveDialog(title: String, ownFiles: Boolean, onRemove: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.title_remove_heading, title)) },
        text = { Text(stringResource(if (ownFiles) R.string.own_files_remove_text else R.string.title_remove_text)) },
        confirmButton = {
            TextButton(onClick = onRemove) { Text(stringResource(R.string.title_remove_confirm), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** Progress of an export, then its result, which stays until closed. */
@Composable
internal fun ExportDialog(state: ExportState, onCancel: () -> Unit, onClose: () -> Unit) {
    val running = state as? ExportState.Running
    AlertDialog(
        // Back cancels; a stray tap outside must not.
        onDismissRequest = { if (running != null) onCancel() else onClose() },
        properties = DialogProperties(dismissOnClickOutside = running == null),
        title = {
            Text(
                when (state) {
                    is ExportState.Running -> if (state.cancelling) {
                        stringResource(R.string.export_cancelling)
                    } else {
                        pluralStringResource(R.plurals.export_running, state.chapters, state.chapters)
                    }
                    is ExportState.Done -> stringResource(R.string.export_done)
                    is ExportState.Failed -> stringResource(R.string.export_failed)
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (state is ExportState.Failed) state.reason.text() else state.name)
                if (running != null) {
                    val bar = Modifier.fillMaxWidth()
                    val color = ComiclyTheme.colors.accentText
                    if (running.pageCount == 0 || running.cancelling) {
                        LinearProgressIndicator(bar, color = color)
                    } else {
                        LinearProgressIndicator(progress = { running.pagesDone.toFloat() / running.pageCount }, modifier = bar, color = color)
                    }
                }
            }
        },
        confirmButton = {
            if (running == null) {
                AccentTextButton(stringResource(R.string.export_close), onClose)
            } else {
                AccentTextButton(stringResource(R.string.cancel), onCancel, enabled = !running.cancelling)
            }
        },
    )
}
