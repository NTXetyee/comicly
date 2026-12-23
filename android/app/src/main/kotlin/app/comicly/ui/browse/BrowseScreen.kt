package app.comicly.ui.browse

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.SourceContentRating
import app.comicly.core.SourceInfo
import app.comicly.ui.Destination
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.common.languageName
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme

/** B1: installed sources, then what the source lists offer. */
@Composable
fun BrowseScreen(navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val vm: BrowseViewModel = viewModel { BrowseViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    val listState = rememberLazyListState()
    OnTabReselected(Destination.Browse) { listState.animateScrollToItem(0) }
    var confirmUninstall by rememberSaveable { mutableStateOf<String?>(null) }
    val pickFiles = rememberSourceFilePicker(vm)

    TopLevelScaffold(
        title = stringResource(R.string.nav_browse),
        actions = {
            // The empty page offers both as buttons.
            if (state.installed.isNotEmpty() || state.available.isNotEmpty()) {
                IconButton(onClick = pickFiles, enabled = "package" !in state.busy) {
                    Icon(painterResource(R.drawable.ic_upload_file), contentDescription = stringResource(R.string.browse_install_files))
                }
                IconButton(onClick = navigator::openSourceLists) {
                    Icon(painterResource(R.drawable.ic_list_alt), contentDescription = stringResource(R.string.settings_source_lists))
                }
            }
        },
    ) { padding ->
        if (state.loading) return@TopLevelScaffold
        if (state.installed.isEmpty() && state.available.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                state.installSummary?.let { InstallSummaryCard(it, vm::dismissInstallSummary, Modifier.padding(16.dp)) }
                val failed = state.lists.firstOrNull { it.error != null }
                EmptyState(
                    icon = R.drawable.ic_explore,
                    title = stringResource(R.string.browse_empty_title),
                    text = failed?.let { "${it.name}: ${listProblem(it.error.orEmpty())}" } ?: stringResource(R.string.browse_empty_text),
                    primaryAction = stringResource(if (state.lists.isEmpty()) R.string.browse_add_list else R.string.settings_source_lists) to
                        navigator::openSourceLists,
                    secondaryAction = stringResource(R.string.browse_install_files) to pickFiles,
                )
            }
            return@TopLevelScaffold
        }
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 840.dp).fillMaxSize().testTag("browse_list"),
                state = listState,
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                state.installSummary?.let { summary ->
                    item(key = "summary") { InstallSummaryCard(summary, vm::dismissInstallSummary, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                }
                if (state.installed.isNotEmpty()) {
                    item(key = "installed", contentType = "header") { BrowseHeader(stringResource(R.string.browse_installed)) }
                    itemsIndexed(state.installed, key = { _, it -> "installed_${it.id}" }, contentType = { _, _ -> "installed" }) { index, source ->
                        Box(Modifier.padding(horizontal = 16.dp).clip(groupShape(index, state.installed.size))) {
                            InstalledSourceRow(
                                source = source,
                                listName = state.listName(source),
                                busy = source.id in state.busy,
                                onOpen = { navigator.openSource(source.id) },
                                onUpdate = { vm.update(source.id) },
                                onTogglePreferred = { vm.setPreferred(if (source.preferred) null else source.id) },
                                onUninstall = { confirmUninstall = source.id },
                            )
                        }
                    }
                }
                if (state.available.isNotEmpty()) {
                    item(key = "available", contentType = "header") { BrowseHeader(stringResource(R.string.browse_available)) }
                    item(key = "filters", contentType = "filters") { AvailableFilters(state, vm) }
                    if (state.shownAvailable.isEmpty()) {
                        item(key = "none", contentType = "none") {
                            Text(
                                stringResource(R.string.browse_none_match),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 32.dp, vertical = 16.dp),
                            )
                        }
                    }
                    itemsIndexed(
                        state.shownAvailable,
                        key = { _, it -> "available_${it.id}_${it.listUrl}" },
                        contentType = { _, _ -> "available" },
                    ) { index, source ->
                        Box(Modifier.padding(horizontal = 16.dp).clip(groupShape(index, state.shownAvailable.size))) {
                            AvailableSourceRow(source, busy = source.id in state.busy, onInstall = { vm.install(source.id) }, listName = state.listName(source))
                        }
                    }
                }
            }
        }
    }

    val doomed = state.installed.firstOrNull { it.id == confirmUninstall }
    if (doomed != null) {
        AlertDialog(
            onDismissRequest = { confirmUninstall = null },
            title = { Text(stringResource(R.string.browse_uninstall_title, doomed.name)) },
            text = { Text(stringResource(R.string.browse_uninstall_text)) },
            confirmButton = {
                TextButton(onClick = {
                    vm.uninstall(doomed.id)
                    confirmUninstall = null
                }) { Text(stringResource(R.string.browse_uninstall), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { AccentTextButton(stringResource(R.string.cancel), { confirmUninstall = null }) },
        )
    }
}

/** Rows of one group look like one card. */
fun groupShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) 24.dp else 0.dp
    val bottom = if (index == count - 1) 24.dp else 0.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** Why a source list couldn't be fetched, in the user's words (the core keeps only the error text). */
@Composable
fun listProblem(error: String): String =
    stringResource(if (error.startsWith("network error")) R.string.list_unreachable else R.string.list_unreadable)

@Composable
private fun BrowseHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = ComiclyTheme.colors.accentText,
        modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

@Composable
private fun AvailableFilters(state: BrowseUiState, vm: BrowseViewModel) {
    Column(Modifier.padding(bottom = 8.dp)) {
        PillSearchField(state.query, vm::setQuery, stringResource(R.string.browse_find), Modifier.fillMaxWidth().testTag("browse_find"))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            var menu by remember { mutableStateOf(false) }
            val all = stringResource(R.string.browse_all_languages)
            val chosen = state.language?.let { languageName(it) } ?: all
            val languageLabel = stringResource(R.string.browse_language_cd, chosen)
            Box {
                LimeFilterChip(
                    label = chosen,
                    selected = state.language != null,
                    onClick = { menu = true },
                    modifier = Modifier.semantics { contentDescription = languageLabel },
                    trailingIcon = R.drawable.ic_arrow_drop_down,
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(all) }, onClick = {
                        menu = false
                        vm.setLanguage(null)
                    })
                    state.languages.forEach { code ->
                        DropdownMenuItem(text = { Text(languageName(code)) }, onClick = {
                            menu = false
                            vm.setLanguage(code)
                        })
                    }
                }
            }
            val nsfwLabel = stringResource(R.string.browse_show_nsfw_cd)
            LimeFilterChip(
                label = stringResource(R.string.browse_show_nsfw),
                selected = state.showNsfw,
                onClick = { vm.setShowNsfw(!state.showNsfw) },
                modifier = Modifier.semantics { contentDescription = nsfwLabel },
            )
            val total = pluralStringResource(R.plurals.sources_count, state.available.size, state.available.size)
            Text(
                if (state.shownAvailable.size == state.available.size) total
                else stringResource(R.string.browse_count_filtered, state.shownAvailable.size, total),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
                textAlign = androidx.compose.ui.text.style.TextAlign.End,
            )
        }
    }
}

@Composable
fun SourceIcon(source: SourceInfo) {
    CoverImage(source.id, source.iconUrl, Modifier.size(40.dp).clip(CircleShape))
}

@Composable
private fun sourceSubtitle(source: SourceInfo, listName: String?): String = listOfNotNull(
    languageName(source.lang),
    "v${source.version}",
    when (source.contentRating) {
        SourceContentRating.PRIMARILY_NSFW -> stringResource(R.string.browse_nsfw)
        SourceContentRating.CONTAINS_NSFW -> stringResource(R.string.browse_some_nsfw)
        SourceContentRating.SAFE -> null
    },
    if (source.preferred) stringResource(R.string.browse_preferred) else null,
    listName,
).joinToString(" · ")

@Composable
private fun InstalledSourceRow(
    source: SourceInfo,
    listName: String?,
    busy: Boolean,
    onOpen: () -> Unit,
    onUpdate: () -> Unit,
    onTogglePreferred: () -> Unit,
    onUninstall: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    SettingsRow(
        title = source.name,
        subtitle = sourceSubtitle(source, listName),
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
fun AvailableSourceRow(source: SourceInfo, busy: Boolean, onInstall: () -> Unit, listName: String? = null) {
    SettingsRow(
        title = source.name,
        subtitle = sourceSubtitle(source, listName),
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
