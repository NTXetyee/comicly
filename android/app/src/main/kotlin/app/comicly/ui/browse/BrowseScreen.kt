package app.comicly.ui.browse

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.SourceInfo
import app.comicly.ui.Destination
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.common.languageName
import app.comicly.ui.nav.TabNavigator

/** B1: installed sources (preferred first) and available sources from the lists. */
@Composable
fun BrowseScreen(navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val vm: BrowseViewModel = viewModel { BrowseViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    val listState = rememberLazyListState()
    OnTabReselected(Destination.Browse) { listState.animateScrollToItem(0) }
    var confirmUninstall by remember { mutableStateOf<SourceInfo?>(null) }

    TopLevelScaffold(
        title = stringResource(R.string.nav_browse),
        actions = {
            IconButton(onClick = vm::refresh, enabled = !state.refreshing) {
                Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.browse_refresh))
            }
            IconButton(onClick = navigator::openSourceLists) {
                Icon(painterResource(R.drawable.ic_list_alt), contentDescription = stringResource(R.string.settings_source_lists))
            }
        },
    ) { padding ->
        if (!state.loading && state.installed.isEmpty() && state.available.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = R.drawable.ic_explore,
                    title = stringResource(R.string.browse_empty_title),
                    text = stringResource(R.string.browse_empty_text),
                    primaryAction = stringResource(R.string.browse_add_list) to navigator::openSourceLists,
                )
            }
            return@TopLevelScaffold
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
            if (state.installed.isNotEmpty()) {
                item(key = "installed") {
                    SettingsGroup(header = stringResource(R.string.browse_installed)) {
                        state.installed.forEach { source ->
                            InstalledSourceRow(
                                source = source,
                                busy = source.id in state.busy,
                                onOpen = { navigator.openSource(source.id) },
                                onUpdate = { vm.update(source.id) },
                                onTogglePreferred = { vm.setPreferred(if (source.preferred) null else source.id) },
                                onUninstall = { confirmUninstall = source },
                            )
                        }
                    }
                }
            }
            state.available.groupBy { it.lang }.toSortedMap().forEach { (lang, sources) ->
                item(key = "available-$lang") {
                    SettingsGroup(header = stringResource(R.string.browse_available_in, languageName(lang))) {
                        sources.forEach { source ->
                            AvailableSourceRow(source, busy = source.id in state.busy, onInstall = { vm.install(source.id) })
                        }
                    }
                }
            }
        }
    }

    confirmUninstall?.let { source ->
        AlertDialog(
            onDismissRequest = { confirmUninstall = null },
            title = { Text(stringResource(R.string.browse_uninstall_title, source.name)) },
            text = { Text(stringResource(R.string.browse_uninstall_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.uninstall(source.id)
                    confirmUninstall = null
                }) { Text(stringResource(R.string.browse_uninstall), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { AccentTextButton(stringResource(R.string.cancel), { confirmUninstall = null }) },
        )
    }
}

@Composable
fun SourceIcon(source: SourceInfo) {
    CoverImage(source.id, source.iconUrl, Modifier.size(40.dp).clip(CircleShape))
}

@Composable
private fun sourceSubtitle(source: SourceInfo): String {
    val parts = mutableListOf(languageName(source.lang), "v${source.version}")
    if (source.preferred) parts += stringResource(R.string.browse_preferred)
    if (source.contentRating != app.comicly.core.SourceContentRating.SAFE) parts += stringResource(R.string.browse_nsfw)
    return parts.joinToString(" · ")
}

@Composable
private fun InstalledSourceRow(
    source: SourceInfo,
    busy: Boolean,
    onOpen: () -> Unit,
    onUpdate: () -> Unit,
    onTogglePreferred: () -> Unit,
    onUninstall: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    SettingsRow(
        title = source.name,
        subtitle = sourceSubtitle(source),
        leading = { SourceIcon(source) },
        onClick = onOpen,
        modifier = Modifier.testTag("source_${source.id}"),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    source.updateAvailable -> FilledTonalButton(onClick = onUpdate) { Text(stringResource(R.string.browse_update)) }
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (source.preferred) R.string.browse_unset_preferred else R.string.browse_set_preferred)) },
                            onClick = {
                                menu = false
                                onTogglePreferred()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.browse_uninstall), color = MaterialTheme.colorScheme.error) },
                            onClick = {
                                menu = false
                                onUninstall()
                            },
                        )
                    }
                }
            }
        },
    )
}

@Composable
fun AvailableSourceRow(source: SourceInfo, busy: Boolean, onInstall: () -> Unit) {
    SettingsRow(
        title = source.name,
        subtitle = sourceSubtitle(source),
        leading = { SourceIcon(source) },
        trailing = {
            if (busy) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Button(onClick = onInstall, modifier = Modifier.testTag("install_${source.id}")) { Text(stringResource(R.string.browse_install)) }
            }
        },
    )
}
