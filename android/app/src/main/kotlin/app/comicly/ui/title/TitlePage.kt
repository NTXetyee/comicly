package app.comicly.ui.title

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.MangaDetails
import app.comicly.core.MangaStatus
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.LanguageLine
import app.comicly.ui.common.displayName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.tracking.labelRes
import app.comicly.ui.tracking.trackerLine
import app.comicly.ui.upscale.UpscaleOffer

/** What the page can ask for. */
class TitleActions(
    val back: () -> Unit = {},
    val retry: () -> Unit = {},
    val browse: () -> Unit = {},
    val library: () -> Unit = {},
    val openWeb: (String) -> Unit = {},
    val resume: () -> Unit = {},
    val markCompleted: () -> Unit = {},
    val open: (ChapterRow) -> Unit = {},
    val toggle: (String) -> Unit = {},
    val selectAll: () -> Unit = {},
    val clearSelection: () -> Unit = {},
    val download: () -> Unit = {},
    val downloadUpscaled: () -> Unit = {},
    val downloadUnreadUpscaled: () -> Unit = {},
    val deleteDownload: () -> Unit = {},
    val markRead: (Boolean) -> Unit = {},
    val markPrevious: () -> Unit = {},
    val export: (List<String>) -> Unit = {},
    val downloadUnread: () -> Unit = {},
    val downloadAll: () -> Unit = {},
    val changeSource: () -> Unit = {},
    val remove: () -> Unit = {},
    val tracking: () -> Unit = {},
)

/** [wide]: tablets show details and chapters side by side. */
@Composable
fun TitlePage(state: TitleUiState, wide: Boolean, actions: TitleActions, upscale: UpscaleOffer? = null) {
    val colors = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    // On phones the header already shows the name; the bar takes it over once that is scrolled away.
    val scrolled by remember(list) { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    // The bar would lie over a chapter picked near the bottom of the screen.
    LaunchedEffect(state.selecting) {
        val picked = state.rows.indexOfFirst { it.key == state.selected.singleOrNull() }
        if (picked < 0) return@LaunchedEffect
        withFrameNanos { }
        list.showAll(picked + if (wide) 1 else 2)
    }
    Scaffold(
        containerColor = colors.surface,
        topBar = {
            if (state.selecting) {
                SelectionTopBar(state.selected.size, actions.clearSelection, actions.selectAll)
            } else {
                TopAppBar(
                    title = { if (wide || scrolled) Text(state.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = {
                        IconButton(onClick = actions.back) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                        }
                    },
                    actions = { TitleMenu(state, actions, upscale) },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
                )
            }
        },
        bottomBar = { if (state.selecting) SelectionBar(state, actions, upscale) },
    ) { padding ->
        when {
            !state.hasContent && state.loading -> Box(Modifier.fillMaxSize().padding(padding), Alignment.Center) {
                CircularProgressIndicator(Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            !state.hasContent -> Box(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                EmptyState(
                    icon = R.drawable.ic_collections_bookmark,
                    title = stringResource(if (state.sourceMissing) R.string.title_source_missing else R.string.source_error_title),
                    text = if (state.sourceMissing) stringResource(R.string.error_source_not_installed) else state.error?.text().orEmpty(),
                    primaryAction = if (state.sourceMissing) {
                        stringResource(R.string.title_go_to_browse) to actions.browse
                    } else {
                        stringResource(R.string.retry) to actions.retry
                    },
                )
            }
            wide -> Row(Modifier.fillMaxSize().padding(padding)) {
                Column(Modifier.width(420.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
                    Header(state, actions, wide = true)
                }
                Surface(
                    color = colors.surfaceContainerLow,
                    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(end = 16.dp),
                ) {
                    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
                        chapters(state, actions)
                    }
                }
            }
            else -> LazyColumn(Modifier.fillMaxSize().padding(padding), state = list, contentPadding = PaddingValues(bottom = 16.dp)) {
                item(key = "header") {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) { Header(state, actions, wide = false) }
                }
                chapters(state, actions)
            }
        }
    }
}

/** Scrolls just far enough to show a row whose end is below the list's. */
private suspend fun LazyListState.showAll(index: Int) {
    fun row() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
    // Entirely below: its first line of pixels in, so that its height is known.
    if (row() == null && index > firstVisibleItemIndex) scrollToItem(index, 1 - layoutInfo.viewportSize.height)
    val hidden = (row() ?: return).let { it.offset + it.size } - layoutInfo.viewportEndOffset
    if (hidden > 0) scrollBy(hidden.toFloat())
}

private fun LazyListScope.chapters(state: TitleUiState, actions: TitleActions) {
    item(key = "count") {
        val count = state.rows.size
        Text(
            when {
                state.loading && count == 0 -> ""
                count == 0 -> stringResource(R.string.title_no_chapters)
                else -> pluralStringResource(R.plurals.title_chapter_count, count, count)
            },
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
        )
    }
    // Prefixed: a chapter key may be any string, also "header".
    items(state.rows, key = { "c:${it.key}" }, contentType = { "chapter" }) { row ->
        val haptics = LocalHapticFeedback.current
        val show = LocalShowMessage.current
        val why = stringResource(
            when {
                row.locked -> R.string.chapter_locked_why
                state.fromAnotherApp -> R.string.chapter_other_app_why
                else -> R.string.chapter_source_missing_why
            },
        )
        ChapterItem(
            row = row,
            opens = state.opens(row),
            selecting = state.selecting,
            selected = row.key in state.selected,
            onClick = {
                when {
                    state.selecting -> actions.toggle(row.key)
                    state.opens(row) -> actions.open(row)
                    else -> show(why)
                }
            },
            onLongClick = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                actions.toggle(row.key)
            },
        )
    }
}

@Composable
private fun Header(state: TitleUiState, actions: TitleActions, wide: Boolean) {
    val colors = MaterialTheme.colorScheme
    val details = state.details
    if (state.error != null || state.offline || state.sourceMissing) Banner(state, actions)
    val cover: @Composable (Modifier) -> Unit = { modifier ->
        CoverImage(state.sourceId, state.coverUrl, modifier.aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)))
    }
    val about: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(state.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() })
            val secondary = MaterialTheme.typography.bodyMedium
            if (details != null) {
                val people = (details.authors + details.artists).distinct()
                if (people.isNotEmpty() || !state.ownFiles) Text(
                    if (people.isEmpty()) stringResource(R.string.title_unknown_author) else people.joinToString(", "),
                    style = secondary,
                    color = colors.onSurfaceVariant,
                )
                if (!state.ownFiles) Text(statusLabel(details), style = secondary, color = colors.onSurfaceVariant)
            }
            // Without the source only its internal id is left, which says nothing.
            LanguageLine(state.sourceId, state.key) {
                if (state.ownFiles) {
                    Text(stringResource(R.string.own_files), style = secondary, color = colors.onSurfaceVariant)
                } else if (state.sourceName.isNotEmpty() && !state.sourceMissing) Text(state.sourceName, style = secondary, color = colors.onSurfaceVariant)
            }
            trackerLine(state.tracking)?.takeIf { state.inLibrary }?.let {
                Text(it, style = secondary, color = ComiclyTheme.colors.accentText, modifier = Modifier.testTag("tracker_line"))
            }
        }
    }
    if (wide) {
        cover(Modifier.width(190.dp))
        Spacer(Modifier.height(16.dp))
        about(Modifier.fillMaxWidth())
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
            cover(Modifier.width(112.dp))
            about(Modifier.weight(1f))
        }
    }
    Spacer(Modifier.height(16.dp))
    Row(Modifier.height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val tracked = state.tracking.tracked.takeIf { state.inLibrary }
        Tile(
            icon = if (state.inLibrary) R.drawable.ic_bookmark_added else R.drawable.ic_bookmark_add,
            label = tracked?.let { stringResource(it.status.labelRes) }
                ?: stringResource(if (state.inLibrary) R.string.title_in_library else R.string.title_add),
            description = stringResource(if (state.inLibrary) R.string.title_in_library_cd else R.string.title_add_to_library),
            active = state.inLibrary,
            enabled = !state.busy,
            onClick = actions.library,
            modifier = Modifier.testTag("library_button"),
        )
        if (state.inLibrary) {
            val name = tracked?.tracker?.displayName
            Tile(
                R.drawable.ic_sync,
                name ?: stringResource(R.string.settings_tracking),
                tracked?.let {
                    stringResource(R.string.title_tracking_cd, it.tracker.displayName, stringResource(it.status.labelRes), it.progress.toInt())
                } ?: stringResource(R.string.settings_tracking),
                onClick = actions.tracking,
                active = tracked != null,
                modifier = Modifier.testTag("tracking_button"),
            )
        }
        details?.url?.takeIf { it.isNotBlank() }?.let { url ->
            Tile(
                R.drawable.ic_open_in_new,
                stringResource(R.string.title_browser),
                stringResource(R.string.title_open_web),
                onClick = { actions.openWeb(url) },
            )
        }
    }
    if (details != null) {
        details.description?.takeIf { it.isNotBlank() }?.let { Description(it) }
        if (details.tags.isNotEmpty()) Tags(details.tags)
    }
    state.resumeTarget?.let { resume ->
        Spacer(Modifier.height(16.dp))
        Button(onClick = actions.resume, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag("resume_button")) {
            Icon(painterResource(R.drawable.ic_play_arrow_fill), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(
                resumeLabel(LocalResources.current, resume),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
    // W5.4: at the end of a series, one tap marks it all read, moves it to Completed and sends that
    // to the tracker.
    if (state.offersCompleted) {
        Spacer(Modifier.height(8.dp))
        FilledTonalButton(onClick = actions.markCompleted, enabled = !state.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Icon(painterResource(R.drawable.ic_task_alt), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.title_mark_completed))
        }
    }
}

@Composable
private fun Banner(state: TitleUiState, actions: TitleActions) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(colors.secondaryContainer)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
    ) {
        val lines = listOfNotNull(
            when {
                state.fromAnotherApp -> stringResource(R.string.title_other_app)
                state.sourceMissing -> stringResource(R.string.title_source_missing)
                else -> state.error?.text()
            },
            if (state.offline && !state.fromAnotherApp) stringResource(R.string.title_offline) else null,
        )
        lines.forEach {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.onSecondaryContainer, modifier = Modifier.padding(end = 8.dp))
        }
        if (state.fromAnotherApp && !state.inLibrary) return@Column
        AccentTextButton(
            stringResource(
                when {
                    state.fromAnotherApp -> R.string.title_change_source
                    state.sourceMissing -> R.string.title_go_to_browse
                    else -> R.string.retry
                },
            ),
            when {
                state.fromAnotherApp -> actions.changeSource
                state.sourceMissing -> actions.browse
                else -> actions.retry
            },
            Modifier.align(Alignment.End),
            enabled = !state.loading,
        )
    }
}

@Composable
private fun RowScope.Tile(
    @DrawableRes icon: Int,
    label: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        color = if (active) colors.secondaryContainer else colors.surfaceContainerHigh,
        contentColor = if (active) colors.onSecondaryContainer else colors.onSurface,
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.weight(1f).fillMaxHeight().semantics {
            contentDescription = description
            role = Role.Button
        },
    ) {
        Column(
            Modifier.heightIn(min = 64.dp).padding(horizontal = 4.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(painterResource(icon), contentDescription = null)
            Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun Description(text: String) {
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    var cut by remember(text) { mutableStateOf(false) }
    val toggle = if (cut || expanded) {
        Modifier.clickable(onClickLabel = stringResource(if (expanded) R.string.title_less else R.string.title_more)) { expanded = !expanded }
    } else {
        Modifier
    }
    Spacer(Modifier.height(16.dp))
    Column(toggle.fillMaxWidth()) {
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!expanded) cut = it.hasVisualOverflow },
        )
        if (cut || expanded) {
            Text(
                stringResource(if (expanded) R.string.title_less else R.string.title_more),
                style = MaterialTheme.typography.labelLarge,
                color = ComiclyTheme.colors.accentText,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Tags stay short; "+N" shows the rest. */
@Composable
private fun Tags(tags: List<String>) {
    var expanded by rememberSaveable(tags) { mutableStateOf(false) }
    Spacer(Modifier.height(12.dp))
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        (if (expanded) tags else tags.take(TAGS_SHOWN)).forEach { Tag(it) }
        if (tags.size > TAGS_SHOWN) {
            val more = stringResource(if (expanded) R.string.title_less else R.string.title_more_tags, tags.size - TAGS_SHOWN)
            Tag(more, onClick = { expanded = !expanded })
        }
    }
}

private const val TAGS_SHOWN = 5

@Composable
private fun Tag(text: String, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = if (onClick != null) ComiclyTheme.colors.accentText else colors.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(colors.surfaceContainerHigh)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

@Composable
private fun statusLabel(details: MangaDetails): String = stringResource(
    when (details.status) {
        MangaStatus.ONGOING -> R.string.status_ongoing
        MangaStatus.COMPLETED -> R.string.status_completed
        MangaStatus.CANCELLED -> R.string.status_cancelled
        MangaStatus.HIATUS -> R.string.status_hiatus
        MangaStatus.UNKNOWN -> R.string.status_unknown
    },
)

@Composable
private fun TitleMenu(state: TitleUiState, actions: TitleActions, upscale: UpscaleOffer?) {
    val downloads = !state.sourceMissing
    val unread = if (downloads) state.unreadToDownload else 0
    // "Download all" only when it is more than the unread ones.
    val all = downloads && state.allToDownload > state.unreadToDownload
    val exportable = state.exportable
    val toUpscale = if (upscale != null) state.unreadToUpscale else 0
    if (unread == 0 && !all && toUpscale == 0 && exportable.isEmpty() && !state.inLibrary) return
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("title_menu")) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun Item(label: String, @DrawableRes icon: Int, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                leadingIcon = { Icon(painterResource(icon), contentDescription = null) },
                onClick = {
                    open = false
                    onClick()
                },
            )
            if (unread > 0) Item(stringResource(R.string.title_download_unread, unread), R.drawable.ic_download, actions.downloadUnread)
            if (all) Item(stringResource(R.string.title_download_all), R.drawable.ic_download, actions.downloadAll)
            if (upscale != null && toUpscale > 0) {
                DropdownMenuItem(
                    text = {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(stringResource(R.string.upscale_download_unread_count, upscale.scale, toUpscale))
                            upscale.warning?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_wand_stars), contentDescription = null) },
                    onClick = {
                        open = false
                        actions.downloadUnreadUpscaled()
                    },
                    modifier = Modifier.widthIn(max = 280.dp),
                )
            }
            if (exportable.isNotEmpty()) {
                Item(stringResource(R.string.title_export_all), R.drawable.ic_save_alt) { actions.export(exportable.map { it.key }) }
            }
            // Without a source of its own the page itself has the button.
            if (state.inLibrary && !state.fromAnotherApp && !state.ownFiles) Item(stringResource(R.string.title_change_source), R.drawable.ic_swap_horiz, actions.changeSource)
            if (state.inLibrary) Item(stringResource(R.string.title_remove), R.drawable.ic_delete, actions.remove)
        }
    }
}

@Composable
private fun SelectionTopBar(count: Int, onClose: () -> Unit, onSelectAll: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    TopAppBar(
        title = {
            Text(
                pluralStringResource(R.plurals.title_selected, count, count),
                maxLines = 1,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.title_end_selection))
            }
        },
        actions = { AccentTextButton(stringResource(R.string.title_select_all), onSelectAll) },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
    )
}

/** Only the actions that apply to the selected chapters (W5.6). */
@Composable
private fun SelectionBar(state: TitleUiState, actions: TitleActions, upscale: UpscaleOffer?) {
    val rows = state.selectedRows
    val can = ChapterActions.of(rows)
    val upscalable = upscale != null && rows.any(state::canUpscale)
    val previous = rows.size == 1 && state.hasUnreadFrom(rows.first().key)
    val exportable = rows.filter(state::opens)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            upscale?.warning?.takeIf { upscalable }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
                )
            }
            // A second line rather than words broken apart, when large text leaves no room for one.
            FlowRow(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp)
                    .testTag("selection_bar"),
                horizontalArrangement = Arrangement.Center,
            ) {
                if (can.download && !state.sourceMissing && !state.ownFiles) BarButton(R.drawable.ic_download, R.string.title_download, actions.download)
                if (upscale != null && upscalable) {
                    BarContent(R.drawable.ic_wand_stars, stringResource(R.string.title_download_upscaled, upscale.scale), actions.downloadUpscaled)
                }
                if (can.markRead) BarButton(R.drawable.ic_check, R.string.title_mark_read) { actions.markRead(true) }
                if (can.markUnread) BarButton(R.drawable.ic_remove_done, R.string.title_mark_unread) { actions.markRead(false) }
                if (can.deleteDownload) BarButton(R.drawable.ic_delete, R.string.title_delete_download, actions.deleteDownload)
                if (previous || exportable.isNotEmpty()) {
                    var open by remember { mutableStateOf(false) }
                    Box {
                        BarContent(R.drawable.ic_more_vert, stringResource(R.string.title_more_actions)) { open = true }
                        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                            if (previous) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.title_mark_previous)) },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_done_all), contentDescription = null) },
                                    onClick = {
                                        open = false
                                        actions.markPrevious()
                                    },
                                )
                            }
                            if (exportable.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.title_export)) },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_save_alt), contentDescription = null) },
                                    onClick = {
                                        open = false
                                        actions.export(exportable.map { it.key })
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BarButton(@DrawableRes icon: Int, label: Int, onClick: () -> Unit) = BarContent(icon, stringResource(label), onClick)

@Composable
private fun BarContent(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    // Two-word labels wrap between the words; the width grows with the text size.
    val widest = 88.dp * LocalDensity.current.fontScale
    Column(
        Modifier
            .widthIn(min = 72.dp, max = widest)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}
