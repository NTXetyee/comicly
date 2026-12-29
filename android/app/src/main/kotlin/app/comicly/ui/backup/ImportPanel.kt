package app.comicly.ui.backup

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.backup.BackupImport
import app.comicly.backup.ImportStage
import app.comicly.backup.ImportState
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.text

/** The buttons of [ImportPanel]. */
class ImportActions(
    val pick: () -> Unit = {},
    val import: () -> Unit = {},
    val cancel: () -> Unit = {},
    val stop: () -> Unit = {},
    val useSettings: (Boolean) -> Unit = {},
)

@Composable
fun rememberImportActions(importer: BackupImport): ImportActions {
    val pick = rememberBackupPicker(importer)
    return remember(importer, pick) { ImportActions(pick, { importer.import() }, importer::clear, importer::stop, importer::setUseSettings) }
}

/** Android's file picker for a backup of any app: what's in the file decides, not its name. */
@Composable
private fun rememberBackupPicker(importer: BackupImport): () -> Unit {
    val resolver = LocalContext.current.applicationContext.contentResolver
    val show = LocalShowMessage.current
    val none = stringResource(R.string.backup_no_picker)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importer.open { resolver.openInputStream(uri) }
    }
    return remember(launcher, show, none) {
        {
            try {
                launcher.launch(arrayOf("*/*"))
            } catch (_: ActivityNotFoundException) {
                show(none)
            }
        }
    }
}

/** Choose a file, see what's in it, import it, read what happened: all in one place that stays until it's closed. */
@Composable
fun ImportPanel(state: ImportState, actions: ImportActions, modifier: Modifier = Modifier) {
    val view = remember { BringIntoViewRequester() }
    LaunchedEffect(state.stage) {
        // The preview and the result are taller than the row they replace.
        if (state.stage == ImportStage.PREVIEW || state.stage == ImportStage.DONE) {
            withFrameNanos { }
            view.bringIntoView()
        }
    }
    Column(modifier.fillMaxWidth().bringIntoViewRequester(view).clip(RoundedCornerShape(24.dp)).testTag("import_panel")) {
        when (state.stage) {
            ImportStage.NONE, ImportStage.READING -> {
                val reading = state.stage == ImportStage.READING
                SettingsRow(
                    title = stringResource(R.string.import_open),
                    subtitle = stringResource(if (reading) R.string.import_reading else R.string.import_open_sub),
                    enabled = !state.busy,
                    onClick = actions.pick,
                    modifier = Modifier.testTag("import_pick"),
                )
                if (reading) LinearProgressIndicator(Modifier.fillMaxWidth())
                state.error?.let { ErrorLine(it.text(), Modifier.background(MaterialTheme.colorScheme.surfaceContainer).padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) }
            }
            ImportStage.PREVIEW -> Preview(state, actions)
            ImportStage.IMPORTING -> Importing(state, actions)
            ImportStage.DONE -> Result(state, actions)
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) { content() }
}

@Composable
private fun Title(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleMedium,
    modifier = Modifier.semantics {
        heading()
        liveRegion = LiveRegionMode.Polite
    },
)

@Composable
private fun Lines(lines: List<String>) = lines.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }

@Composable
internal fun ErrorLine(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.error,
    modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
)

@Composable
private fun Preview(state: ImportState, actions: ImportActions) {
    val summary = state.summary ?: return
    val resources = LocalResources.current
    Card {
        Title(summary.title(resources))
        Lines(summary.lines(resources, state.installedSources))
        if (summary.hasSettings) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .toggleable(state.useSettings, role = Role.Checkbox, onValueChange = actions.useSettings)
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = state.useSettings, onCheckedChange = null)
                Text(stringResource(R.string.import_use_settings), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text(stringResource(R.string.import_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        state.error?.let { ErrorLine(it.text()) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            AccentTextButton(stringResource(R.string.cancel), actions.cancel)
            Button(onClick = actions.import, enabled = !state.busy, modifier = Modifier.testTag("import_go")) { Text(stringResource(R.string.import_button)) }
        }
    }
}

@Composable
private fun Importing(state: ImportState, actions: ImportActions) {
    val progress = state.progress
    Card {
        Text(
            when {
                state.stopping -> stringResource(R.string.import_stopping)
                progress == null -> stringResource(R.string.import_adding)
                else -> progress.text(LocalResources.current)
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (progress == null) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                AccentTextButton(stringResource(R.string.import_stop), actions.stop, enabled = state.canStop)
            }
        }
    }
}

@Composable
private fun Result(state: ImportState, actions: ImportActions) {
    val result = state.result ?: return
    val resources = LocalResources.current
    Card {
        Title(result.title(resources))
        Lines(result.lines(resources))
        result.problems.forEach { ErrorLine(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            AccentTextButton(stringResource(R.string.import_close), actions.cancel, Modifier.testTag("import_close"))
        }
    }
}
