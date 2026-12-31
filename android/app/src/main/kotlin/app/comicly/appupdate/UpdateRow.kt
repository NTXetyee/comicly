package app.comicly.appupdate

import android.content.ActivityNotFoundException
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.R
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.text
import kotlinx.coroutines.launch

@Composable
fun rememberAppUpdates(): AppUpdates {
    val context = LocalContext.current
    val core = LocalCoreGateway.current
    return remember(core) { AppUpdates.of(context, core) }
}

/** Installs the update: backup, then Android's own question. */
@Composable
fun rememberInstall(updates: AppUpdates): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val show = LocalShowMessage.current
    val none = stringResource(R.string.update_no_installer)
    return {
        scope.launch {
            val file = updates.prepare() ?: return@launch
            try {
                context.startActivity(installIntent(context, file))
            } catch (_: ActivityNotFoundException) {
                show(none)
            }
        }
    }
}

/** "Update to v2.0", at the top of Settings and in About. Nothing while there is no newer version. */
@Composable
fun UpdateRow(state: AppUpdateState, onInstall: () -> Unit, modifier: Modifier = Modifier) {
    val update = state.update ?: return
    val busy = state.step != UpdateStep.Idle
    SettingsRow(
        title = stringResource(R.string.update_to, update.version),
        subtitle = when {
            state.step == UpdateStep.Downloading -> stringResource(R.string.update_downloading)
            state.error != null -> state.error.text()
            state.file != null -> stringResource(R.string.update_ready)
            else -> stringResource(R.string.update_size, ((update.size + 524_288uL) / 1_048_576uL).toInt())
        },
        icon = R.drawable.ic_update,
        enabled = !busy,
        onClick = onInstall,
        modifier = modifier.testTag("app_update").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

/** The same line for the top of Settings, with the state of this app. */
@Composable
fun UpdateLine() {
    val updates = rememberAppUpdates()
    val state by updates.state.collectAsStateWithLifecycle()
    if (state.update != null) SettingsGroup { UpdateRow(state, rememberInstall(updates)) }
}
