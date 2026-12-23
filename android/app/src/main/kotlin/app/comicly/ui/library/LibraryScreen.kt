package app.comicly.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.CoverTitle
import app.comicly.core.LibraryItem
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.LocalAppearance
import app.comicly.ui.ReaderRequest
import app.comicly.ui.settings.SettingsPage
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.LocalWidthClass
import app.comicly.ui.OnTabReselected
import app.comicly.ui.WidthClass
import app.comicly.ui.common.CoverBadge
import app.comicly.ui.common.CoverCard
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme

/** L1 (grid) / L2 (list) / L12 (empty). */
@Composable
fun LibraryScreen(navigator: TabNavigator, onBrowse: () -> Unit) {
    val core = LocalCoreGateway.current
    val vm: LibraryViewModel = viewModel { LibraryViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val show = LocalShowMessage.current
    val compact = LocalWidthClass.current == WidthClass.Compact
    val settings = LocalAppearance.current?.settings?.collectAsStateWithLifecycle()?.value
    // Grid or list, stored in the core (AppSettings.library_list_view).
    val appearance = LocalAppearance.current
    val listLayout = settings?.libraryListView ?: false
    val setListLayout: (Boolean) -> Unit = { on -> appearance?.update { it.copy(libraryListView = on) } }
    var displayMenu by remember { mutableStateOf(false) }

    val listScroll = rememberScrollState()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    OnTabReselected(Destination.Library) {
        listScroll.animateScrollTo(0)
        if (gridState.layoutInfo.totalItemsCount > 0) gridState.animateScrollToItem(0)
        if (listState.layoutInfo.totalItemsCount > 0) listState.animateScrollToItem(0)
    }

    val app = LocalAppNavigator.current
    val open: (LibraryItem) -> Unit = { navigator.openTitle(it.sourceId, it.key) }

    TopLevelScaffold(
        title = stringResource(R.string.nav_library),
        actions = {
            if (compact) {
                IconButton(onClick = navigator::openUpdates) {
                    Icon(painterResource(R.drawable.ic_notifications), contentDescription = stringResource(R.string.library_updates))
                }
                IconButton(onClick = navigator::openDownloads) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = stringResource(R.string.nav_downloads))
                }
            }
            Box {
                IconButton(onClick = { displayMenu = true }) {
                    Icon(painterResource(R.drawable.ic_tune), contentDescription = stringResource(R.string.library_display))
                }
                DropdownMenu(expanded = displayMenu, onDismissRequest = { displayMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_grid)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_grid_view), contentDescription = null) },
                        trailingIcon = if (!listLayout) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.selected)) } } else null,
                        onClick = { setListLayout(false); displayMenu = false },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.library_list)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_view_list), contentDescription = null) },
                        trailingIcon = if (listLayout) { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.selected)) } } else null,
                        onClick = { setListLayout(true); displayMenu = false },
                    )
                }
            }
        },
        // Owner decision #10 applies to iOS; Android keeps the folder row (tracker folders shown, #12).
        header = { FolderTabs(state, onSelect = vm::selectFolder) },
    ) { padding ->
        Box(Modifier.fillMaxSize()) {
            when {
                state.loading -> Box(Modifier.fillMaxSize().padding(padding))
                state.items.isEmpty() -> Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(listScroll),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (state.selectedFolderId == null || state.libraryEmpty) {
                        EmptyState(
                            icon = R.drawable.ic_collections_bookmark,
                            title = stringResource(R.string.library_empty_title),
                            text = stringResource(R.string.library_empty_text),
                            primaryAction = stringResource(R.string.library_connect_tracker) to { app.openSettings(SettingsPage.Tracking) },
                            secondaryAction = stringResource(R.string.library_browse_sources) to onBrowse,
                        )
                    } else {
                        EmptyState(
                            icon = R.drawable.ic_folder,
                            title = stringResource(R.string.library_empty_folder_title),
                            text = stringResource(R.string.library_empty_folder_text, state.selectedFolder.name),
                        )
                    }
                }
                listLayout -> LibraryList(state.items, settings, padding, listState, open)
                else -> LibraryGrid(
                    items = state.items,
                    settings = settings,
                    columns = if (compact) {
                        GridCells.Fixed((settings?.gridColumnsPortrait?.toInt() ?: 3).coerceIn(2, 5))
                    } else {
                        GridCells.Fixed((settings?.gridColumnsLandscape?.toInt() ?: 5).coerceIn(2, 10))
                    },
                    padding = padding,
                    compact = compact,
                    state = gridState,
                    onOpen = open,
                )
            }
            val resume = state.resume
            val resumeLabel = resume?.let { stringResource(R.string.resume_cd, it.title) }.orEmpty()
            if (compact && resume != null && settings?.resumeButton != false && state.items.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { app.openReader(ReaderRequest(resume.sourceId, resume.key)) },
                    icon = { Icon(painterResource(R.drawable.ic_play_arrow_fill), contentDescription = null) },
                    text = { Text(stringResource(R.string.nav_resume)) },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(16.dp)
                        .semantics { contentDescription = resumeLabel },
                )
            }
        }
    }
}

@Composable
private fun FolderTabs(state: LibraryUiState, onSelect: (Long?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = ComiclyTheme.colors.accentText
    PrimaryScrollableTabRow(
        selectedTabIndex = state.selectedIndex,
        containerColor = colors.surface,
        contentColor = colors.onSurfaceVariant,
        edgePadding = 8.dp,
    ) {
        state.folders.forEachIndexed { index, folder ->
            val name = folder.name.ifEmpty { stringResource(R.string.library_all) }
            val selected = index == state.selectedIndex
            val description = if (folder.count > 0) stringResource(R.string.library_folder_count, name, folder.count) else name
            Tab(
                selected = selected,
                onClick = { onSelect(folder.id) },
                selectedContentColor = accent,
                unselectedContentColor = colors.onSurfaceVariant,
                modifier = Modifier.semantics { contentDescription = description },
                text = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(name, maxLines = 1)
                        if (folder.count > 0) CountBadge(folder.count, selected)
                    }
                },
            )
        }
    }
}

@Composable
private fun CountBadge(count: Int, selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    val extra = ComiclyTheme.colors
    Text(
        count.toString(),
        style = MaterialTheme.typography.labelSmall,
        color = if (selected) extra.onUnread else colors.onSurfaceVariant,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) extra.unread else colors.surfaceContainerHighest)
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}

/** Badges per Settings › Library (unread, downloaded); TalkBack text to match. */
@Composable
private fun badgesFor(item: LibraryItem, settings: AppSettings?): Pair<List<CoverBadge>, String> {
    val badges = mutableListOf<CoverBadge>()
    val spoken = mutableListOf(item.name)
    if (settings?.badgeUnread != false && item.unreadCount > 0u) {
        badges += CoverBadge(item.unreadCount.toString(), accent = true)
        spoken += pluralStringResource(R.plurals.badge_unread, item.unreadCount.toInt(), item.unreadCount.toInt())
    }
    if (settings?.badgeDownloaded != false && item.downloadedCount > 0u) {
        badges += CoverBadge("↓${item.downloadedCount}", accent = false)
        spoken += stringResource(R.string.badge_downloaded)
    }
    return badges to spoken.joinToString(", ")
}

@Composable
private fun LibraryGrid(
    items: List<LibraryItem>,
    settings: AppSettings?,
    columns: GridCells,
    padding: PaddingValues,
    compact: Boolean,
    state: LazyGridState,
    onOpen: (LibraryItem) -> Unit,
) {
    LazyVerticalGrid(
        columns = columns,
        state = state,
        contentPadding = PaddingValues(
            start = if (compact) 12.dp else 24.dp,
            end = if (compact) 12.dp else 24.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 96.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 9.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items, key = { it.titleId }) { item ->
            val (badges, spoken) = badgesFor(item, settings)
            CoverCard(
                sourceId = item.sourceId,
                title = item.name,
                coverUrl = item.coverUrl,
                description = spoken,
                onClick = { onOpen(item) },
                coverTitle = settings?.coverTitle ?: CoverTitle.ON_COVER,
                badges = badges,
            )
        }
    }
}

@Composable
private fun LibraryList(
    items: List<LibraryItem>,
    settings: AppSettings?,
    padding: PaddingValues,
    state: androidx.compose.foundation.lazy.LazyListState,
    onOpen: (LibraryItem) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 96.dp)) {
        items(items, key = { it.titleId }) { item ->
            val (badges, spoken) = badgesFor(item, settings)
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(item) }
                    .semantics(mergeDescendants = true) { contentDescription = spoken }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CoverImage(item.sourceId, item.coverUrl, Modifier.width(46.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
                Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                badges.firstOrNull { it.accent }?.let {
                    Text(
                        it.text,
                        style = MaterialTheme.typography.labelMedium,
                        color = ComiclyTheme.colors.onUnread,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(ComiclyTheme.colors.unread).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
        }
    }
}
