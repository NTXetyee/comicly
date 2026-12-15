package app.comicly.ui.browse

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

    PageScaffold(
        title = stringResource(R.string.settings_source_lists),
        onBack = onBack,
        actions = {
            IconButton(onClick = vm::refresh, enabled = !state.refreshing) {
                Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.browse_refresh))
            }
        },
    ) {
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
                val sub = list.error?.let { stringResource(R.string.lists_error, it) } ?: list.url
                SettingsRow(
                    title = list.name,
                    subtitle = sub,
                    leading = { RowIcon(R.drawable.ic_list_alt) },
                    value = stringResource(R.string.lists_count, list.sourceCount.toInt()),
                    trailing = {
                        IconButton(onClick = { vm.removeList(list.url) }, enabled = list.url !in state.busy) {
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
        SettingsGroup(footer = stringResource(R.string.file_footer)) {
            val pick = rememberSourceFilePicker(vm)
            SettingsRow(
                title = stringResource(R.string.file_install),
                subtitle = stringResource(R.string.file_install_sub),
                leading = { RowIcon(R.drawable.ic_download) },
                tint = true,
                enabled = "package" !in state.busy,
                onClick = pick,
            )
        }
    }
}

/** System file picker for a source file (.aix); the bytes go to install_source_package. */
@Composable
fun rememberSourceFilePicker(vm: BrowseViewModel): () -> Unit {
    val context = androidx.compose.ui.platform.LocalContext.current
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            vm.installPackage {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
                }
            }
        }
    }
    // .aix has no registered MIME type; files usually come as zip or octet-stream.
    return { launcher.launch(arrayOf("application/octet-stream", "application/zip", "application/x-zip-compressed", "*/*")) }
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
