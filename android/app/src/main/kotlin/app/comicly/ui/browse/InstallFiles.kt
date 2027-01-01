package app.comicly.ui.browse

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.ui.common.AccentTextButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException

/** System file picker for source files (.aix), several at once. */
@Composable
fun rememberSourceFilePicker(vm: BrowseViewModel): () -> Unit {
    val context = LocalContext.current.applicationContext
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        vm.installPackages(uris.map { sourceFile(context, it) })
    }
    // .aix has no registered MIME type; files usually come as zip or octet-stream.
    return { launcher.launch(arrayOf("application/octet-stream", "application/zip", "application/x-zip-compressed", "*/*")) }
}

private fun sourceFile(context: Context, uri: Uri): SourceFile {
    val name = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment.orEmpty()
    return SourceFile(name) {
        withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw FileNotFoundException()
        }
    }
}

/** The result of installing files; stays until dismissed or the next action. */
@Composable
fun InstallSummaryCard(summary: InstallSummary, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (summary.failures.isEmpty()) colors.secondaryContainer else colors.errorContainer)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp)
            .testTag("install_summary"),
    ) {
        Text(
            summary.text(LocalResources.current),
            style = MaterialTheme.typography.bodyMedium,
            color = if (summary.failures.isEmpty()) colors.onSecondaryContainer else colors.onErrorContainer,
            modifier = Modifier.padding(end = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
        AccentTextButton(stringResource(R.string.install_dismiss), onDismiss, Modifier.align(Alignment.End))
    }
}
