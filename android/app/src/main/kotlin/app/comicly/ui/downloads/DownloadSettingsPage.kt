package app.comicly.ui.downloads

import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.downloads.DownloadStorage
import app.comicly.downloads.formatBytes
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow

/** T6 Settings › Downloads. */
@Composable
fun DownloadSettingsPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current.applicationContext
    val vm = viewModel {
        DownloadSettingsViewModel(core, DownloadStorage.phoneDir(context)) { DownloadStorage.cardDirs(context) }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    DownloadSettingsContent(state, onBack, vm::choose)
}

@Composable
fun DownloadSettingsContent(state: DownloadSettingsUiState, onBack: (() -> Unit)?, onChoose: (String) -> Unit) {
    PageScaffold(title = stringResource(R.string.settings_downloads), onBack = onBack) {
        val used = state.usedBytes ?: return@PageScaffold
        SettingsGroup(
            header = stringResource(R.string.downloads_storage),
            footer = stringResource(R.string.downloads_location_footer).takeIf { state.locations.isNotEmpty() },
        ) {
            state.locations.forEach { location ->
                val available = location.freeBytes != null
                SettingsRow(
                    title = stringResource(location.name),
                    subtitle = location.freeBytes
                        ?.let { stringResource(R.string.downloads_location_free, formatBytes(it)) }
                        ?: stringResource(R.string.downloads_location_missing),
                    enabled = available,
                    leading = { RadioButton(selected = location.selected, onClick = null, enabled = available) },
                    modifier = Modifier.selectable(
                        selected = location.selected,
                        enabled = available,
                        role = Role.RadioButton,
                        onClick = { onChoose(location.path) },
                    ),
                )
            }
            SettingsRow(
                title = stringResource(R.string.downloads_used_by),
                value = if (used == 0L) stringResource(R.string.downloads_nothing) else formatBytes(used),
            )
        }
    }
}
