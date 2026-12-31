package app.comicly.files

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.R
import app.comicly.core.AddFilesResult
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoreMessages
import app.comicly.ui.common.UiText
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme

/** "Add files…" in the library: the phone's own picker, straight away. Turns while files are being added. */
@Composable
fun AddFilesButton(folderIds: List<Long>) {
    val context = LocalContext.current
    val core = LocalCoreGateway.current
    val files = remember(core) { OwnFiles.of(context, core) }
    val state by files.state.collectAsStateWithLifecycle()
    val show = LocalShowMessage.current
    val noPicker = stringResource(R.string.backup_no_picker)
    val folders by rememberUpdatedState(folderIds)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        files.add(uris.map { OwnFiles.picked(context, it) }, folders)
    }
    val adding = stringResource(R.string.own_files_adding)
    IconButton(
        onClick = { runCatching { picker.launch(OwnFiles.TYPES) }.onFailure { show(noPicker) } },
        enabled = !state.busy,
        modifier = Modifier.testTag("add_files"),
    ) {
        if (state.busy) {
            CircularProgressIndicator(Modifier.size(22.dp).semantics { contentDescription = adding }, color = ComiclyTheme.colors.accentText, strokeWidth = 2.dp)
        } else {
            Icon(painterResource(R.drawable.ic_add), contentDescription = stringResource(R.string.own_files_add))
        }
    }
}

/** Shows where added files went: the title they made, or the library; and which ones weren't added. */
@Composable
fun OwnFilesResult(onTitle: (key: String) -> Unit, onLibrary: () -> Unit) {
    val context = LocalContext.current
    val core = LocalCoreGateway.current
    val files = remember(core) { OwnFiles.of(context, core) }
    val state by files.state.collectAsStateWithLifecycle()
    var problems by remember { mutableStateOf<AddFilesResult?>(null) }
    var error by remember { mutableStateOf<UiText?>(null) }
    val title by rememberUpdatedState(onTitle)
    val library by rememberUpdatedState(onLibrary)
    LaunchedEffect(state) {
        val result = state.result
        if (result == null && state.error == null) return@LaunchedEffect
        files.shown()
        error = state.error
        if (result == null) return@LaunchedEffect
        val only = result.onlyTitle
        when {
            only != null -> title(only)
            result.added > 0u || result.known > 0u -> library()
        }
        problems = result.takeIf { it.problems.isNotEmpty() }
    }
    val failed = problems
    when {
        error != null -> Explain(stringResource(R.string.own_files_failed), { error = null }) { Text(error?.text().orEmpty()) }
        failed != null -> {
            val count = failed.problems.size
            Explain(pluralStringResource(R.plurals.own_files_problems, count, count), { problems = null }) {
                failed.problems.forEach {
                    Column {
                        Text(it.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                        Text(CoreMessages.translate(LocalResources.current, it.reason), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun Explain(title: String, onClose: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    title = { Text(title) },
    text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } },
    confirmButton = { AccentTextButton(stringResource(R.string.import_close), onClose) },
)
