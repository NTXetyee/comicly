package app.comicly.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.LibraryItem
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppearance
import app.comicly.ui.OnTabReselected
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.LocalWidthClass
import app.comicly.ui.WidthClass
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.theme.ComiclyTheme

/** L1 (grid) / L12 (empty). M0: the core library is empty, so the empty state shows. */
@Composable
fun LibraryScreen(onBrowse: () -> Unit) {
    val core = LocalCoreGateway.current
    val vm: LibraryViewModel = viewModel { LibraryViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val show = LocalShowMessage.current
    val compact = LocalWidthClass.current == WidthClass.Compact
    val settings = LocalAppearance.current?.settings?.collectAsStateWithLifecycle()?.value

    val updatesComing = stringResource(R.string.sources_coming)
    val displayComing = stringResource(R.string.display_coming)
    val trackersComing = stringResource(R.string.trackers_coming)
    val importComing = stringResource(R.string.import_coming)

    val listScroll = rememberScrollState()
    val gridState = rememberLazyGridState()
    OnTabReselected(Destination.Library) {
        listScroll.animateScrollTo(0)
        gridState.animateScrollToItem(0)
    }

    TopLevelScaffold(
        title = stringResource(R.string.nav_library),
        actions = {
            if (compact) {
                IconButton(onClick = { show(updatesComing) }) {
                    Icon(painterResource(R.drawable.ic_notifications), contentDescription = stringResource(R.string.library_updates))
                }
            }
            IconButton(onClick = { show(displayComing) }) {
                Icon(painterResource(R.drawable.ic_tune), contentDescription = stringResource(R.string.library_display))
            }
        },
        header = { FolderTabs(state, onSelect = vm::selectFolder) },
    ) { padding ->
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
                        primaryAction = stringResource(R.string.library_connect_tracker) to { show(trackersComing) },
                        secondaryAction = stringResource(R.string.library_browse_sources) to onBrowse,
                        linkAction = stringResource(R.string.library_import_backup) to { show(importComing) },
                    )
                } else {
                    EmptyState(
                        icon = R.drawable.ic_folder,
                        title = stringResource(R.string.library_empty_folder_title),
                        text = stringResource(R.string.library_empty_folder_text, state.selectedFolder.name),
                    )
                }
            }
            else -> LibraryGrid(
                items = state.items,
                columns = if (compact) GridCells.Fixed((settings?.gridColumnsPortrait?.toInt() ?: 3).coerceIn(2, 5)) else GridCells.Fixed((settings?.gridColumnsLandscape?.toInt() ?: 5).coerceIn(2, 10)),
                padding = padding,
                compact = compact,
                state = gridState,
            )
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

/** Minimal cover grid for when titles exist (M1 brings covers, badges and the title page). */
@Composable
private fun LibraryGrid(items: List<LibraryItem>, columns: GridCells, padding: PaddingValues, compact: Boolean, state: LazyGridState) {
    LazyVerticalGrid(
        columns = columns,
        state = state,
        contentPadding = PaddingValues(
            start = if (compact) 12.dp else 24.dp,
            end = if (compact) 12.dp else 24.dp,
            top = padding.calculateTopPadding() + 8.dp,
            bottom = padding.calculateBottomPadding() + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 9.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(items, key = { it.titleId }) { item ->
            Column {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                )
                Text(
                    item.name,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}
