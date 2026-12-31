package app.comicly.ui.updates

import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.ChapterUpdate
import app.comicly.library.LibraryRefresher
import app.comicly.library.text
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.ReaderRequest
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.LanguageLine
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.chapterName
import app.comicly.ui.common.spokenLanguage
import app.comicly.ui.library.BarAction
import app.comicly.ui.library.PullRefresh
import app.comicly.ui.library.SelectionBottomBar
import app.comicly.ui.library.SelectionMark
import app.comicly.ui.library.SelectionTopBar
import app.comicly.ui.library.refreshAction
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/** L10 Updates: new chapters grouped by day. On tablets it is a rail tab ([onBack] is null). */
@Composable
fun UpdatesScreen(navigator: TabNavigator, onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val vm: UpdatesViewModel = viewModel { UpdatesViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val app = LocalAppNavigator.current
    val resources = LocalResources.current
    MessageEffect(state.message, vm::messageShown)
    BackHandler(enabled = state.selecting, onBack = vm::endSelection)

    val refresher = remember(core) { LibraryRefresher.of(core) }
    val refresh by refresher.state.collectAsStateWithLifecycle()
    // The status line under the bar says how it went.
    val onRefresh: () -> Unit = { refresher.refresh() }
    val refreshLabel = stringResource(R.string.refresh)
    val status = refresh.status?.let { remember(it, resources) { it.text(resources) } }

    val listState = rememberLazyListState()
    val emptyScroll = rememberScrollState()
    OnTabReselected(Destination.Updates) {
        emptyScroll.animateScrollTo(0)
        if (state.items.isNotEmpty()) listState.animateScrollToItem(0)
    }
    // At the top, stay there: chapters just found must be seen.
    remember(state.items.firstOrNull()?.id) {
        Snapshot.withoutReadObservation {
            if (listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0) listState.requestScrollToItem(0)
        }
        state.items
    }
    val atEnd by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 5
        }
    }
    LaunchedEffect(atEnd, state.items.size) { if (atEnd) vm.loadMore() }

    val zone = remember { ZoneId.systemDefault() }
    val groups = remember(state.items) { state.items.groupBy { Instant.ofEpochSecond(it.foundAt).atZone(zone).toLocalDate() } }
    val colors = MaterialTheme.colorScheme

    Scaffold(
        containerColor = colors.surface,
        topBar = {
            if (state.selecting) {
                val one = state.selectedItems.singleOrNull()
                SelectionTopBar(
                    count = state.selected.size,
                    allSelected = state.selected.size >= state.items.size,
                    onClose = vm::endSelection,
                    onSelectAll = vm::selectAll,
                    more = if (one == null) emptyList() else listOf(
                        BarAction(R.drawable.ic_open_in_new, stringResource(R.string.action_open_title)) {
                            vm.endSelection()
                            navigator.openTitle(one.sourceId, one.mangaKey)
                        },
                    ),
                )
            } else {
                TopAppBar(
                    title = {
                        Text(
                            stringResource(R.string.nav_updates),
                            modifier = Modifier.semantics { heading() }.refreshAction(refreshLabel, onRefresh),
                        )
                    },
                    navigationIcon = {
                        if (onBack != null) {
                            IconButton(onClick = onBack) {
                                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
                )
            }
        },
        bottomBar = {
            if (state.selecting) {
                val items = state.selectedItems
                SelectionBottomBar(
                    buildList {
                        if (items.any(state::canDownload)) {
                            add(BarAction(R.drawable.ic_download, stringResource(R.string.action_download)) { vm.download(items) })
                        }
                        if (items.any { !it.read }) {
                            add(BarAction(R.drawable.ic_done_all, stringResource(R.string.action_mark_read)) { vm.setRead(items, true) })
                        }
                        if (items.any { it.read }) {
                            add(BarAction(R.drawable.ic_remove_done, stringResource(R.string.action_mark_unread)) { vm.setRead(items, false) })
                        }
                    },
                    working = false,
                )
            }
        },
    ) { padding ->
        PullRefresh(
            refreshing = refresh.running,
            onRefresh = onRefresh,
            enabled = !state.selecting,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            when {
                state.loading -> Unit
                state.items.isEmpty() -> Column(Modifier.fillMaxSize().verticalScroll(emptyScroll)) {
                    status?.let { StatusLine(it, Modifier.padding(horizontal = 16.dp)) }
                    EmptyState(
                        icon = R.drawable.ic_notifications,
                        title = stringResource(R.string.updates_empty_title),
                        text = stringResource(R.string.updates_none_text),
                    )
                }
                else -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                    LazyColumn(
                        Modifier.widthIn(max = 840.dp).fillMaxSize().testTag("updates_list"),
                        state = listState,
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    ) {
                        if (status != null) item(key = "status", contentType = "status") { StatusLine(status, Modifier) }
                        groups.forEach { (day, items) ->
                            item(key = "day-$day", contentType = "day") { DayHeader(day, zone) }
                            itemsIndexed(items, key = { _, it -> it.id }, contentType = { _, _ -> "chapter" }) { index, item ->
                                val top = if (index == 0) 16.dp else 0.dp
                                val bottom = if (index == items.lastIndex) 16.dp else 0.dp
                                UpdateRow(
                                    item = item,
                                    state = state,
                                    modifier = Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)),
                                    refresh = refreshLabel to onRefresh,
                                    onOpen = {
                                        if (state.selecting) {
                                            vm.toggle(item.id)
                                        } else {
                                            app.openReader(ReaderRequest(item.sourceId, item.mangaKey, item.chapter.key))
                                        }
                                    },
                                    onSelect = { vm.toggle(item.id) },
                                    onDownload = { vm.download(listOf(item)) },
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
private fun StatusLine(text: String, modifier: Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(top = 4.dp),
    )
}

@Composable
private fun DayHeader(day: LocalDate, zone: ZoneId) {
    val today = LocalDate.now()
    val label = when (day) {
        today -> stringResource(R.string.history_today)
        today.minusDays(1) -> stringResource(R.string.history_yesterday)
        else -> DateUtils.formatDateTime(
            LocalContext.current,
            day.atStartOfDay(zone).toInstant().toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY,
        )
    }
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        color = ComiclyTheme.colors.accentText,
        modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UpdateRow(
    item: ChapterUpdate,
    state: UpdatesUiState,
    modifier: Modifier,
    refresh: Pair<String, () -> Unit>,
    onOpen: () -> Unit,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val selecting = state.selecting
    val isSelected = item.id in state.selected
    val chapter = chapterName(item.chapter)
    val queued = item.id in state.queued
    val canDownload = state.canDownload(item)
    val spoken = listOfNotNull(
        item.title,
        spokenLanguage(item.sourceId, item.mangaKey),
        chapter,
        if (item.read) stringResource(R.string.updates_read) else null,
        if (item.downloaded) stringResource(R.string.updates_downloaded) else null,
        if (queued && !item.downloaded) stringResource(R.string.updates_queued) else null,
    ).joinToString(", ")
    val selectLabel = stringResource(R.string.select)
    val downloadLabel = stringResource(R.string.action_download)
    Row(
        modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.secondaryContainer else colors.surfaceContainer),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .weight(1f)
                .combinedClickable(onClick = onOpen, onLongClickLabel = selectLabel, onLongClick = onSelect)
                .clearAndSetSemantics {
                    contentDescription = spoken
                    role = if (selecting) Role.Checkbox else Role.Button
                    if (selecting) selected = isSelected
                    onClick { onOpen(); true }
                    onLongClick(selectLabel) { onSelect(); true }
                    customActions = listOfNotNull(
                        CustomAccessibilityAction(refresh.first) { refresh.second(); true },
                        if (canDownload && !selecting) CustomAccessibilityAction(downloadLabel) { onDownload(); true } else null,
                    )
                }
                .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 8.dp)
                .alpha(if (item.read) 0.55f else 1f),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverImage(item.sourceId, item.coverUrl, Modifier.width(42.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LanguageLine(item.sourceId, item.mangaKey) {
                    Text(chapter, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Box(Modifier.padding(end = 4.dp).heightIn(min = 48.dp).size(48.dp), contentAlignment = Alignment.Center) {
            when {
                selecting -> SelectionMark(isSelected, Modifier)
                item.downloaded -> Icon(
                    painterResource(R.drawable.ic_download_done),
                    contentDescription = stringResource(R.string.updates_downloaded),
                    tint = ComiclyTheme.colors.accentText,
                )
                queued -> Icon(
                    painterResource(R.drawable.ic_schedule),
                    contentDescription = stringResource(R.string.updates_queued),
                    tint = colors.onSurfaceVariant,
                )
                canDownload -> IconButton(onClick = onDownload) {
                    Icon(
                        painterResource(R.drawable.ic_download),
                        contentDescription = stringResource(R.string.updates_download_cd, item.title, chapter),
                    )
                }
            }
        }
    }
}
