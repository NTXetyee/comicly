package app.comicly.appupdate

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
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

/** Android lets Comicly install apps. Asked once; read again whenever the page comes back. */
@Composable
private fun mayInstall(): Boolean {
    val context = LocalContext.current
    var may by remember { mutableStateOf(context.packageManager.canRequestPackageInstalls()) }
    LifecycleResumeEffect(Unit) {
        may = context.packageManager.canRequestPackageInstalls()
        onPauseOrDispose {}
    }
    return may
}

/**
 * Installs the update: backup, then Android's own question. The first time Android wants a permission: its
 * installer would ask for it too, but stops there, so the user would have to tap a second time.
 */
@Composable
fun rememberInstall(updates: AppUpdates): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val show = LocalShowMessage.current
    val none = stringResource(R.string.update_no_installer)
    val install: () -> Unit = {
        scope.launch {
            val file = updates.prepare() ?: return@launch
            try {
                context.startActivity(installIntent(context, file))
            } catch (_: ActivityNotFoundException) {
                show(none)
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (context.packageManager.canRequestPackageInstalls()) install()
    }
    return {
        if (context.packageManager.canRequestPackageInstalls()) {
            install()
        } else {
            try {
                permission.launch(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, "package:${context.packageName}".toUri()))
            } catch (_: ActivityNotFoundException) {
                // No such page on this device: its installer has to ask.
                install()
            }
        }
    }
}

/** "Update to v2.0", at the top of Settings and in About. Nothing while there is no newer version. */
@Composable
fun UpdateRow(state: AppUpdateState, onInstall: () -> Unit, modifier: Modifier = Modifier, allowed: Boolean = mayInstall()) {
    val update = state.update ?: return
    val busy = state.step != UpdateStep.Idle
    SettingsRow(
        title = stringResource(R.string.update_to, update.version),
        subtitle = when {
            state.step == UpdateStep.Downloading -> stringResource(R.string.update_downloading)
            state.error != null -> state.error.text()
            !allowed -> stringResource(R.string.update_allow)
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
