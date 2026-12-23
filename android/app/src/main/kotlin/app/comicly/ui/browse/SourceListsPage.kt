package app.comicly.ui.browse

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.RowIcon
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.theme.ComiclyTheme

/** T9 Settings › Source Lists: the lists, add by URL, remove. Starts empty: Comicly ships no sources. */
@Composable
fun SourceListsPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val vm: BrowseViewModel = viewModel { BrowseViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    var confirmRemove by rememberSaveable { mutableStateOf<String?>(null) }

    PageScaffold(
        title = stringResource(R.string.settings_source_lists),
        onBack = onBack,
        actions = {
            if (state.lists.isNotEmpty()) {
                IconButton(onClick = vm::refresh, enabled = !state.refreshing) {
                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.browse_refresh))
                }
            }
        },
    ) {
        // What the last refresh did stays on the page.
        refreshStatus(state)?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        state.installSummary?.let { InstallSummaryCard(it, vm::dismissInstallSummary, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) }
        if (!state.loading && state.lists.isEmpty()) {
            EmptyState(
                icon = R.drawable.ic_list_alt,
                title = stringResource(R.string.lists_empty_title),
                text = stringResource(R.string.lists_empty_text),
            )
        } else SettingsGroup(
            header = stringResource(R.string.lists_yours),
            footer = stringResource(R.string.lists_footer),
        ) {
            state.lists.forEach { list ->
                val problem = list.error?.let { listProblem(it) }
                SettingsRow(
                    title = list.name,
                    subtitle = listOfNotNull(
                        problem,
                        list.url,
                        pluralStringResource(R.plurals.sources_count, list.sourceCount.toInt(), list.sourceCount.toInt()),
                    ).joinToString("\n"),
                    leading = { RowIcon(R.drawable.ic_list_alt) },
                    trailing = {
                        IconButton(onClick = { confirmRemove = list.url }, enabled = list.url !in state.busy) {
                            Icon(
                                painterResource(R.drawable.ic_delete),
                                contentDescription = stringResource(R.string.lists_remove_cd, list.name),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    },
                )
            }
        }
        SettingsGroup(header = stringResource(R.string.lists_add)) {
            AddListField(
                busy = state.busy.isNotEmpty(),
                error = state.addListError?.let { stringResource(it) },
                onChange = vm::clearAddListError,
                onAdd = { url, clear -> vm.addList(url, clear) },
            )
        }
        SettingsGroup {
            val pick = rememberSourceFilePicker(vm)
            SettingsRow(
                title = stringResource(R.string.file_install),
                subtitle = stringResource(R.string.file_install_sub),
                leading = { RowIcon(R.drawable.ic_upload_file) },
                tint = true,
                enabled = "package" !in state.busy,
                onClick = pick,
            )
        }
    }

    val doomed = state.lists.firstOrNull { it.url == confirmRemove }
    if (doomed != null) {
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text(stringResource(R.string.lists_remove_title, doomed.name)) },
            text = { Text(stringResource(R.string.lists_remove_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.removeList(doomed.url)
                    confirmRemove = null
                }) { Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { AccentTextButton(stringResource(R.string.cancel), { confirmRemove = null }) },
        )
    }
}

@Composable
private fun refreshStatus(state: BrowseUiState): String? {
    if (state.refreshing) return stringResource(R.string.lists_updating)
    val done = state.refreshed ?: return null
    return if (done.failed > 0) {
        pluralStringResource(R.plurals.lists_updated_failed, done.failed, done.failed)
    } else {
        pluralStringResource(R.plurals.lists_updated, done.lists, done.lists)
    }
}

@Composable
fun AddListField(busy: Boolean, error: String?, onChange: () -> Unit, onAdd: (String, () -> Unit) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    val accent = ComiclyTheme.colors.accentText
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedTextField(
            value = url,
            onValueChange = {
                url = it
                onChange()
            },
            label = { Text(stringResource(R.string.lists_url)) },
            singleLine = true,
            isError = error != null,
            supportingText = error?.let { { Text(it) } },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onAdd(url) { url = "" } }),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent),
            modifier = Modifier.weight(1f),
        )
        Button(onClick = { onAdd(url) { url = "" } }, enabled = !busy && url.isNotBlank()) { Text(stringResource(R.string.lists_add_button)) }
    }
}
