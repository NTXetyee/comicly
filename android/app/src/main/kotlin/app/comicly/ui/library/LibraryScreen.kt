package app.comicly.ui.library

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.backup.BackupImport
import app.comicly.core.CoverTapAction
import app.comicly.core.LibraryItem
import app.comicly.files.AddFilesButton
import app.comicly.files.OWN_FILES
import app.comicly.library.LibraryRefresher
import app.comicly.library.text
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.LocalWidthClass
import app.comicly.ui.OnTabReselected
import app.comicly.ui.ReaderRequest
import app.comicly.ui.WidthClass
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.folderName
import app.comicly.ui.migration.ChangeSourceSheet
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.settings.SettingsPage
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.upscale.rememberUpscaleOffer
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** What a bulk action says afterwards: failures never hide what worked. */
fun BulkResult.text(resources: Resources): String? {
    val worked = done?.resolve(resources)
    val problem = error?.resolve(resources)
    return when {
        failed == 0 -> worked
        worked == null -> problem
        else -> resources.getQuantityString(R.plurals.result_failed, failed, worked, failed, problem.orEmpty())
    }
}

/** L1 (grid) / L2 (list) / L5 (selection) / L12 (empty). */
@Composable
fun LibraryScreen(navigator: TabNavigator, onBrowse: () -> Unit) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current
    val vm: LibraryViewModel = viewModel { LibraryViewModel(core, LibraryPrefs.Stored(context)) }
    val state by vm.state.collectAsStateWithLifecycle()
    val app = LocalAppNavigator.current
    val show = LocalShowMessage.current
    val resources = LocalResources.current
    val compact = LocalWidthClass.current == WidthClass.Compact
    val upscale = rememberUpscaleOffer()
    val settings = state.settings
    val listLayout = settings?.libraryListView == true
    var displaySheet by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    var changingSource by rememberSaveable { mutableStateOf<Long?>(null) }

    val refresher = remember(core) { LibraryRefresher.of(core) }
    val refresh by refresher.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val onRefresh: () -> Unit = {
        val job = refresher.refresh()
        scope.launch {
            job.join()
            // Still running means this pull joined another refresh, which reports itself.
            if (!refresher.state.value.running) refresher.state.value.status?.text(resources)?.let(show)
        }
    }
    val refreshLabel = stringResource(R.string.refresh)

    state.result?.let { result ->
        LaunchedEffect(result) {
            result.text(resources)?.let(show)
            vm.resultShown()
        }
    }
    BackHandler(enabled = state.selecting, onBack = vm::endSelection)

    // One page per folder, side by side; the pager says which one is open.
    val pager = rememberPagerState(state.selectedIndex) { state.folders.size }
    val folders by rememberUpdatedState(state.folders)
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage }.drop(1).collect { index -> folders.getOrNull(index)?.let { vm.selectFolder(it.id) } }
    }
    // The first load, or a folder that was hidden or deleted: to where the library is now.
    LaunchedEffect(state.folders.map { it.id }) {
        if (!pager.isScrollInProgress && pager.currentPage != state.selectedIndex) pager.scrollToPage(state.selectedIndex)
    }
    val toTop = remember { HashMap<Any, suspend () -> Unit>() }
    OnTabReselected(Destination.Library) { toTop[folderKey(state.selectedFolderId)]?.invoke() }

    val resume: (LibraryItem) -> Unit = { app.openReader(ReaderRequest(it.sourceId, it.key)) }
    val details: (LibraryItem) -> Unit = { navigator.openTitle(it.sourceId, it.key) }
    val open: (LibraryItem) -> Unit = {
        when {
            state.selecting -> vm.toggle(it.titleId)
            settings?.tapOnCover == CoverTapAction.RESUME_READING -> resume(it)
            else -> details(it)
        }
    }
    val itemActions = listOf(CustomAccessibilityAction(refreshLabel) { onRefresh(); true })
    val colors = MaterialTheme.colorScheme

    Scaffold(
        containerColor = colors.surface,
        topBar = {
            Column {
                if (state.selecting) {
                    val one = state.items.singleOrNull { it.titleId in state.selected && state.selected.size == 1 }
                    val more = buildList {
                        // The other thing a tap can do, for one title: a tap itself does the first.
                        if (one != null && !state.working) {
                            if (settings?.tapOnCover == CoverTapAction.RESUME_READING) {
                                add(BarAction(R.drawable.ic_info, stringResource(R.string.action_open_details)) { vm.endSelection(); details(one) })
                            } else {
                                add(BarAction(R.drawable.ic_play_arrow, stringResource(R.string.action_resume_reading)) { vm.endSelection(); resume(one) })
                            }
                        }
                        if (upscale != null && state.actions.downloadUpscaled && !state.working) {
                            val label = stringResource(R.string.upscale_download_unread, upscale.scale)
                            add(BarAction(R.drawable.ic_wand_stars, label, note = upscale.warning, onClick = vm::downloadUnreadUpscaled))
                        }
                        // The reader's own files have no other source.
                        val movable = state.items.filter { it.titleId in state.selected && it.sourceId != OWN_FILES }.map { it.titleId }
                        if (!state.working && movable.isNotEmpty()) {
                            add(
                                // One title gets the sheet; several their own page, and what stays is still selected on return.
                                BarAction(R.drawable.ic_swap_horiz, stringResource(R.string.action_change_source)) {
                                    if (movable.size == 1) changingSource = movable.single() else navigator.openMoveTitles(movable)
                                },
                            )
                        }
                    }
                    SelectionTopBar(
                        count = state.selected.size,
                        allSelected = state.selected.size >= state.items.size,
                        onClose = vm::endSelection,
                        onSelectAll = vm::selectAll,
                        more = more,
                    )
                } else {
                    TopAppBar(
                        title = {
                            Text(
                                stringResource(R.string.nav_library),
                                modifier = Modifier.semantics { heading() }.refreshAction(refreshLabel, onRefresh),
                            )
                        },
                        actions = {
                            if (compact) {
                                IconButton(onClick = navigator::openUpdates) {
                                    Icon(painterResource(R.drawable.ic_notifications), contentDescription = stringResource(R.string.library_updates))
                                }
                                IconButton(onClick = navigator::openDownloads) {
                                    Icon(painterResource(R.drawable.ic_download), contentDescription = stringResource(R.string.nav_downloads))
                                }
                            }
                            // Added while one of the user's own folders is open, they go in there.
                            AddFilesButton(listOfNotNull(state.selectedFolder.id.takeIf { state.selectedFolder.custom }))
                            DisplayButton(state.options.filterCount) { displaySheet = true }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
                    )
                }
                // Owner decision #10 applies to iOS; Android keeps the folder row (tracker folders shown, #12).
                FolderTabs(state, pager, onSelect = { index -> scope.launch { pager.animateScrollToPage(index) } })
            }
        },
        bottomBar = {
            if (state.selecting) {
                val actions = buildList {
                    add(BarAction(R.drawable.ic_folder, stringResource(R.string.action_folders), onClick = vm::openFolders))
                    if (state.actions.markRead) add(BarAction(R.drawable.ic_done_all, stringResource(R.string.action_mark_read), onClick = vm::markRead))
                    if (state.actions.markUnread) add(BarAction(R.drawable.ic_remove_done, stringResource(R.string.action_mark_unread), onClick = vm::markUnread))
                    if (state.actions.download) add(BarAction(R.drawable.ic_download, stringResource(R.string.action_download_unread), onClick = vm::downloadUnread))
                    add(BarAction(R.drawable.ic_delete, stringResource(R.string.action_remove), danger = true) { confirmRemove = true })
                }
                SelectionBottomBar(actions, state.working)
            }
        },
    ) { padding ->
        PullRefresh(
            refreshing = refresh.running,
            onRefresh = onRefresh,
            enabled = !state.selecting,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            val showResume = compact && state.showResume && !state.selecting
            HorizontalPager(
                state = pager,
                // What is selected belongs to one folder.
                userScrollEnabled = !state.selecting,
                key = { index -> folderKey(state.folders.getOrNull(index)?.id) },
                modifier = Modifier.fillMaxSize().testTag("library_pages"),
            ) { index ->
                val folder = state.folders.getOrNull(index)
                val page = folder?.let { state.pages[it.id] }
                if (folder != null && page != null && !state.loading) {
                    FolderContent(
                        page = page,
                        listLayout = listLayout,
                        columns = if (compact) {
                            (settings?.gridColumnsPortrait?.toInt() ?: 3).coerceIn(2, 5)
                        } else {
                            (settings?.gridColumnsLandscape?.toInt() ?: 5).coerceIn(2, 10)
                        },
                        compact = compact,
                        bottom = if (compact && !state.selecting && page.hasResume && settings?.resumeButton == true) 96.dp else 16.dp,
                        onToTop = { scroll -> if (scroll != null) toTop[folderKey(folder.id)] = scroll else toTop.remove(folderKey(folder.id)) },
                        empty = {
                            when {
                                state.libraryEmpty -> EmptyState(
                                    icon = R.drawable.ic_collections_bookmark,
                                    title = stringResource(R.string.library_empty_title),
                                    text = stringResource(R.string.library_empty_text),
                                    primaryAction = stringResource(R.string.library_browse_sources) to onBrowse,
                                    secondaryAction = stringResource(R.string.library_connect_tracker) to { app.openSettings(SettingsPage.Tracking) },
                                    linkAction = stringResource(R.string.library_open_backup) to {
                                        BackupImport.of(core).pickWhenShown = true
                                        app.openSettings(SettingsPage.Backups)
                                    },
                                )
                                page.nothingMatches -> EmptyState(
                                    icon = R.drawable.ic_filter_list,
                                    title = stringResource(R.string.library_no_matches_title),
                                    text = stringResource(R.string.library_no_matches_text),
                                    primaryAction = stringResource(R.string.library_clear_filters) to vm::clearFilters,
                                )
                                else -> EmptyState(
                                    icon = R.drawable.ic_folder,
                                    title = stringResource(R.string.library_empty_folder_title),
                                    text = stringResource(R.string.library_empty_folder_text, folderName(folder.name, folder.statusKey).ifEmpty { stringResource(R.string.library_all) }),
                                )
                            }
                        },
                        row = { item ->
                            LibraryRow(
                                item = item,
                                // An id says nothing; the row says "Needs a source" instead.
                                sourceName = if (item.sourceId == OWN_FILES) stringResource(R.string.own_files) else state.sourceNames[item.sourceId],
                                settings = settings,
                                signedIn = state.signedIn,
                                selecting = state.selecting,
                                isSelected = item.titleId in state.selected,
                                actions = itemActions,
                                onClick = { open(item) },
                                onSelect = { vm.toggle(item.titleId) },
                            )
                        },
                        cover = { item ->
                            LibraryCover(
                                item = item,
                                settings = settings,
                                signedIn = state.signedIn,
                                selecting = state.selecting,
                                isSelected = item.titleId in state.selected,
                                actions = itemActions,
                                onClick = { open(item) },
                                onSelect = { vm.toggle(item.titleId) },
                            )
                        },
                    )
                }
            }
            val last = state.resume
            if (showResume && last != null) {
                val label = stringResource(R.string.resume_cd, last.title)
                ExtendedFloatingActionButton(
                    onClick = { app.openReader(ReaderRequest(last.sourceId, last.key)) },
                    icon = { Icon(painterResource(R.drawable.ic_play_arrow_fill), contentDescription = null) },
                    text = { Text(stringResource(R.string.nav_resume)) },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).semantics { contentDescription = label },
                )
            }
        }
    }

    changingSource?.let { id ->
        ChangeSourceSheet(
            titleId = id,
            onDismiss = { changingSource = null },
            onMoved = { _, _ ->
                changingSource = null
                vm.endSelection()
            },
        )
    }
    if (displaySheet) {
        DisplaySheet(listLayout, state.options, onList = vm::setListLayout, onOptions = vm::setOptions, onDismiss = { displaySheet = false })
    }
    state.folderChoices?.let { SelectionFolderSheet(it, onToggle = vm::toggleFolder, onCreated = vm::addFolder, onSave = vm::applyFolders, onDismiss = vm::dismissFolders) }
    if (confirmRemove && state.selecting) {
        RemoveDialog(
            names = state.items.filter { it.titleId in state.selected }.map { it.name },
            ownFiles = state.items.any { it.titleId in state.selected && it.sourceId == OWN_FILES },
            onConfirm = {
                confirmRemove = false
                vm.remove()
            },
            onDismiss = { confirmRemove = false },
        )
    }
}

/** A folder's page keeps its place under this, also when folders are added, moved or deleted. */
private fun folderKey(id: Long?): Any = id ?: "all"

/** One folder: its covers or rows, or why there are none. Each keeps its own place. */
@Composable
private fun FolderContent(
    page: FolderPage,
    listLayout: Boolean,
    columns: Int,
    compact: Boolean,
    bottom: Dp,
    /** Hands over how to scroll to the top; null when the page goes. */
    onToTop: ((suspend () -> Unit)?) -> Unit,
    empty: @Composable () -> Unit,
    row: @Composable (LibraryItem) -> Unit,
    cover: @Composable (LibraryItem) -> Unit,
) {
    val emptyScroll = rememberScrollState()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()
    DisposableEffect(Unit) {
        onToTop {
            emptyScroll.animateScrollTo(0)
            if (gridState.layoutInfo.totalItemsCount > 0) gridState.animateScrollToItem(0)
            if (listState.layoutInfo.totalItemsCount > 0) listState.animateScrollToItem(0)
        }
        onDispose { onToTop(null) }
    }
    // Another sort or filter starts at the top; coming back from a title or another folder keeps the place.
    val order = page.options.toString()
    var shownOrder by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(order) {
        if (shownOrder != null && shownOrder != order) {
            gridState.scrollToItem(0)
            listState.scrollToItem(0)
        }
        shownOrder = order
    }
    // At the top, stay at the top: a title that moves to the front must be seen there.
    remember(page.items) {
        // In composition: the request must be in before the new list is measured.
        Snapshot.withoutReadObservation {
            if (gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0) gridState.requestScrollToItem(0)
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
        }
        page.items
    }
    when {
        page.items.isEmpty() -> Column(
            Modifier.fillMaxSize().verticalScroll(emptyScroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { empty() }
        listLayout -> LazyColumn(
            Modifier.fillMaxSize().testTag("library_list"),
            state = listState,
            contentPadding = PaddingValues(bottom = bottom),
        ) {
            items(page.items, key = { it.titleId }, contentType = { "row" }) { row(it) }
        }
        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            contentPadding = PaddingValues(
                start = if (compact) 12.dp else 24.dp,
                end = if (compact) 12.dp else 24.dp,
                top = 8.dp,
                bottom = bottom,
            ),
            horizontalArrangement = Arrangement.spacedBy(if (compact) 9.dp else 14.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 10.dp else 16.dp),
            modifier = Modifier.fillMaxSize().testTag("library_grid"),
        ) {
            items(page.items, key = { it.titleId }, contentType = { "cover" }) { cover(it) }
        }
    }
}

@Composable
private fun DisplayButton(filters: Int, onClick: () -> Unit) {
    val description = if (filters > 0) pluralStringResource(R.plurals.library_display_filtered, filters, filters) else stringResource(R.string.library_display)
    IconButton(onClick = onClick, modifier = Modifier.testTag("library_display")) {
        BadgedBox(
            badge = {
                if (filters > 0) Badge(containerColor = ComiclyTheme.colors.unread, contentColor = ComiclyTheme.colors.onUnread) { Text(filters.toString()) }
            },
        ) {
            Icon(painterResource(R.drawable.ic_tune), contentDescription = description)
        }
    }
}

@Composable
private fun RemoveDialog(names: List<String>, ownFiles: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val one = names.size == 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                if (one) stringResource(R.string.remove_one_title, names.first())
                else pluralStringResource(R.plurals.remove_many_title, names.size, names.size),
            )
        },
        text = {
            val text = stringResource(if (one) R.string.remove_one_text else R.string.remove_many_text)
            Text(if (!ownFiles) text else if (one) stringResource(R.string.own_files_remove_text) else text + " " + stringResource(R.string.own_files_remove_copies))
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag("remove_confirm")) {
                Text(stringResource(R.string.action_remove), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

@Composable
private fun FolderTabs(state: LibraryUiState, pager: PagerState, onSelect: (Int) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val accent = ComiclyTheme.colors.accentText
    // The pager's, not the library's: it is ahead while a finger moves the page.
    val current = pager.currentPage.coerceIn(state.folders.indices)
    PrimaryScrollableTabRow(
        selectedTabIndex = current,
        indicator = { TabRowDefaults.PrimaryIndicator(Modifier.follow(this, pager).testTag("library_tab_line"), width = Dp.Unspecified, color = accent) },
        containerColor = colors.surface,
        contentColor = colors.onSurfaceVariant,
        edgePadding = 8.dp,
    ) {
        state.folders.forEachIndexed { index, folder ->
            val name = folderName(folder.name, folder.statusKey).ifEmpty { stringResource(R.string.library_all) }
            val selected = index == current
            val description = if (folder.count > 0) pluralStringResource(R.plurals.library_folder_titles, folder.count, name, folder.count) else name
            Tab(
                selected = selected,
                onClick = { onSelect(index) },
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

/** The line under the tabs moves along with the page, from under one name to under the next. */
private fun Modifier.follow(row: TabIndicatorScope, pager: PagerState): Modifier = with(row) {
    tabIndicatorLayout { measurable, constraints, tabs ->
        if (tabs.isEmpty()) return@tabIndicatorLayout layout(0, 0) {}
        val at = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, tabs.lastIndex.toFloat())
        val from = tabs[at.toInt()]
        val to = tabs[minOf(at.toInt() + 1, tabs.lastIndex)]
        val part = at - at.toInt()
        val width = lerp(from.contentWidth, to.contentWidth, part).roundToPx()
        val middle = lerp(from.left + from.width / 2, to.left + to.width / 2, part).roundToPx()
        val line = measurable.measure(constraints.copy(minWidth = width, maxWidth = width, minHeight = 0))
        // The row itself centres this layout in the selected tab; that part is taken off again.
        val selected = tabs[pager.currentPage.coerceIn(tabs.indices)]
        val centred = maxOf(0, (selected.width.roundToPx() - constraints.maxWidth) / 2)
        layout(constraints.maxWidth, constraints.maxHeight) {
            line.placeRelative(middle - width / 2 - centred, constraints.maxHeight - line.height)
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
