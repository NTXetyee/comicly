package app.comicly.ui.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.TrackedTitle
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.LanguageLine
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.displayName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme

/** Tracker titles that have no source yet, to link by hand. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinkTitlesScreen(onBack: () -> Unit) {
    val tracking = tracking()
    val vm: LinkTitlesViewModel = viewModel { LinkTitlesViewModel(tracking) }
    val state by vm.state.collectAsStateWithLifecycle()
    val sync by tracking.sync.state.collectAsStateWithLifecycle()
    val signIn = rememberTrackerSignIn { vm.load() }
    MessageEffect(state.message, vm::messageShown)
    LaunchedEffect(vm) { vm.load() }
    var trackingTitle by rememberSaveable { mutableStateOf<Long?>(null) }

    val colors = MaterialTheme.colorScheme
    val tracker = state.tracker
    val name = tracker.displayName
    Scaffold(
        containerColor = colors.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.tracking_link_titles)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
            )
        },
    ) { padding ->
        when {
            state.loading -> Unit
            !state.signedIn -> Box(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                EmptyState(
                    icon = R.drawable.ic_link,
                    title = stringResource(R.string.center_not_connected, name),
                    text = stringResource(R.string.center_connect_text, name),
                    primaryAction = stringResource(R.string.tracking_connect) to { signIn(tracker) },
                )
            }
            else -> {
                val matching = sync.matching?.takeIf { it.done < it.total }
                LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 24.dp)) {
                    item(key = "intro") {
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.link_intro, name), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                            if (matching != null) {
                                Text(
                                    stringResource(R.string.link_matching, matching.done.toInt(), matching.total.toInt(), matching.linked.toInt()),
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                )
                            }
                        }
                    }
                    unlinked(state, searching = matching != null, onSearchAgain = vm::searchAgain, onLink = vm::openLink)
                    removed(state, onKeep = vm::keep, onRemove = vm::remove)
                    linked(state, onChange = vm::openLink, onUnlink = vm::unlink)
                    untracked(state) { trackingTitle = it }
                }
            }
        }
    }

    state.link?.let { link ->
        ModalBottomSheet(onDismissRequest = vm::closeLink, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            LinkSearchContent(link, name, vm::setQuery, vm::search, vm::select, vm::link)
        }
    }
    trackingTitle?.let { TrackingSheet(it, onDismiss = { trackingTitle = null }) }
}

private fun LazyListScope.header(key: String, text: @Composable () -> String, action: (@Composable () -> Unit)? = null) {
    item(key = key) {
        Row(
            Modifier.fillMaxWidth().padding(start = 32.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text(),
                style = MaterialTheme.typography.titleSmall,
                color = ComiclyTheme.colors.accentText,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            action?.invoke()
        }
    }
}

private fun LazyListScope.unlinked(state: LinkTitlesState, searching: Boolean, onSearchAgain: () -> Unit, onLink: (TrackedTitle) -> Unit) {
    val count = state.unlinked.size
    header(
        "unlinked",
        {
            val name = state.tracker.displayName
            when {
                count > 0 -> pluralStringResource(R.plurals.link_to_link, count, count)
                state.linked.isEmpty() && state.removed.isEmpty() -> stringResource(R.string.link_no_list, name)
                else -> stringResource(R.string.link_all_linked, name)
            }
        },
        if (count > 0) {
            {
                AccentTextButton(
                    stringResource(R.string.link_search_again),
                    onSearchAgain,
                    enabled = !searching,
                    modifier = Modifier.testTag("search_again"),
                )
            }
        } else {
            null
        },
    )
    items(state.unlinked, key = { "u:${it.mediaId}" }) { entry ->
        val spoken = stringResource(R.string.link_button_cd, entry.title)
        TitleRow(entry.title, entry.coverUrl, "", detail(entry)) {
            FilledTonalButton(
                onClick = { onLink(entry) },
                modifier = Modifier.testTag("link_${entry.mediaId}").semantics { contentDescription = spoken },
            ) { Text(stringResource(R.string.link_button)) }
        }
    }
}

private fun LazyListScope.removed(state: LinkTitlesState, onKeep: (TrackedTitle) -> Unit, onRemove: (TrackedTitle) -> Unit) {
    if (state.removed.isEmpty()) return
    header("removed", { stringResource(R.string.link_removed_header, state.tracker.displayName) })
    items(state.removed, key = { "r:${it.mediaId}" }) { entry ->
        val keep = stringResource(R.string.link_keep_cd, entry.title)
        val remove = stringResource(R.string.link_remove_cd, entry.title)
        TitleRow(
            entry.title,
            entry.coverUrl,
            "",
            stringResource(R.string.link_removed_text, entry.tracker.displayName),
            below = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onKeep(entry) }, modifier = Modifier.testTag("keep_${entry.mediaId}").semantics { contentDescription = keep }) {
                        Text(stringResource(R.string.link_keep), color = MaterialTheme.colorScheme.onSurface)
                    }
                    OutlinedButton(onClick = { onRemove(entry) }, modifier = Modifier.testTag("remove_${entry.mediaId}").semantics { contentDescription = remove }) {
                        Text(stringResource(R.string.link_remove), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
        )
    }
}

private fun LazyListScope.linked(state: LinkTitlesState, onChange: (TrackedTitle) -> Unit, onUnlink: (TrackedTitle) -> Unit) {
    if (state.linked.isEmpty()) return
    header("linked", { stringResource(R.string.link_linked) })
    items(state.linked, key = { "l:${it.mediaId}" }) { entry ->
        TitleRow(entry.title, entry.coverUrl, "", detail(entry)) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }, modifier = Modifier.testTag("more_${entry.mediaId}")) {
                    Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.link_more_cd, entry.title))
                }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.link_change)) },
                        onClick = {
                            open = false
                            onChange(entry)
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.link_unlink)) },
                        onClick = {
                            open = false
                            onUnlink(entry)
                        },
                    )
                }
            }
        }
    }
}

private fun LazyListScope.untracked(state: LinkTitlesState, onTrack: (Long) -> Unit) {
    if (state.untracked.isEmpty()) return
    header("untracked", { stringResource(R.string.link_untracked_header, state.tracker.displayName) })
    items(state.untracked, key = { "n:${it.titleId}" }) { item ->
        val spoken = stringResource(R.string.link_track_cd, item.name)
        TitleRow(item.name, item.coverUrl, item.sourceId, null) {
            FilledTonalButton(
                onClick = { onTrack(item.titleId) },
                modifier = Modifier.testTag("track_${item.titleId}").semantics { contentDescription = spoken },
            ) { Text(stringResource(R.string.sheet_track)) }
        }
    }
}

@Composable
private fun detail(entry: TrackedTitle): String {
    val status = stringResource(entry.status.labelRes)
    return if (entry.progress > 0u) "$status · ${stringResource(R.string.chapter_short, entry.progress.toString())}" else status
}

@Composable
private fun TitleRow(
    title: String,
    coverUrl: String?,
    sourceId: String,
    detail: String?,
    below: (@Composable () -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainer)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(sourceId, coverUrl, Modifier.width(40.dp).height(56.dp).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis)
                if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            action?.invoke()
        }
        below?.invoke()
    }
}

/** Apart from the sheet so tests can drive it: under Robolectric a text field in a window never idles. */
@Composable
internal fun LinkSearchContent(
    link: LinkSearch,
    trackerName: String,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onSelect: (String) -> Unit,
    onLink: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = ComiclyTheme.colors.accentText
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.link_sheet_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.link_sheet_text, link.entry.title, trackerName),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        OutlinedTextField(
            value = link.query,
            onValueChange = onQuery,
            singleLine = true,
            label = { Text(stringResource(R.string.link_sheet_search)) },
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(
                onSearch = {
                    focus.clearFocus()
                    onSearch()
                },
            ),
            colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent),
            modifier = Modifier.fillMaxWidth().testTag("link_query"),
        )
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            items(link.results, key = { it.id }) { found ->
                val selected = found.id == link.selected
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) colors.secondaryContainer else colors.surfaceContainer)
                        .selectable(selected = selected, role = Role.RadioButton) {
                            focus.clearFocus()
                            onSelect(found.id)
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("candidate_${found.key}"),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(found.sourceId, found.coverUrl, Modifier.width(40.dp).height(56.dp).clip(RoundedCornerShape(6.dp)))
                    Column(Modifier.weight(1f)) {
                        Text(found.title, style = MaterialTheme.typography.bodyLarge)
                        LanguageLine(found.sourceId, found.key) {
                            Text(found.sourceName, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                    }
                    if (selected) Icon(painterResource(R.drawable.ic_check_circle_fill), contentDescription = null, tint = accent)
                }
            }
        }
        if (link.searching) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), color = accent, strokeWidth = 2.dp)
                Text(stringResource(R.string.link_sheet_searching), style = MaterialTheme.typography.bodyMedium)
            }
        } else if (link.results.isEmpty() && link.error == null) {
            Text(
                stringResource(R.string.link_sheet_nothing),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        link.error?.let {
            Text(
                it.text(),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
        Button(
            onClick = onLink,
            enabled = link.pick != null && !link.linking,
            modifier = Modifier.fillMaxWidth().testTag("link_confirm"),
        ) { Text(stringResource(if (link.linking) R.string.link_sheet_linking else R.string.link_button)) }
    }
}
