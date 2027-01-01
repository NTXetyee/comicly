package app.comicly.ui.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.DownloadState
import app.comicly.downloads.DownloadsRuntime
import app.comicly.downloads.formatBytes
import app.comicly.downloads.isChallenge
import app.comicly.ui.Destination
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.LanguageLine
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.text
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme

/** L11 Downloads: a rail tab on tablets ([onBack] null), a page of the Library tab on phones. */
@Composable
fun DownloadsScreen(navigator: TabNavigator, onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current
    val vm = viewModel { DownloadsViewModel(core, DownloadsRuntime.pause(context, core)) }
    val state by vm.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    if (onBack == null) OnTabReselected(Destination.Downloads) { list.animateScrollToItem(0) }
    MessageEffect(state.message, vm::messageShown)
    DownloadsContent(
        state = state,
        onBack = onBack,
        list = list,
        onOpen = { navigator.openTitle(it.item.sourceId, it.item.mangaKey) },
        onTogglePause = vm::togglePause,
        onCancelAll = vm::cancelAll,
        onCancel = { vm.cancel(it.item.id) },
        onRetry = { vm.retry(it.item.id) },
        onCheck = vm::passCheckAndRetry,
        onMove = { row, by -> vm.move(row.item.id, by) },
    )
}

@Composable
fun DownloadsContent(
    state: DownloadsUiState,
    onBack: (() -> Unit)?,
    onOpen: (DownloadRow) -> Unit = {},
    onTogglePause: () -> Unit = {},
    onCancelAll: () -> Unit = {},
    onCancel: (DownloadRow) -> Unit = {},
    onRetry: (DownloadRow) -> Unit = {},
    onCheck: (DownloadRow) -> Unit = {},
    onMove: (DownloadRow, Int) -> Unit = { _, _ -> },
    list: LazyListState = rememberLazyListState(),
) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    var confirmCancel by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        containerColor = colors.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_downloads), Modifier.semantics { heading() }) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                        }
                    }
                },
                actions = {
                    state.action?.let { action ->
                        val resume = action == QueueAction.RESUME
                        IconButton(onClick = onTogglePause, modifier = Modifier.testTag("downloads_pause")) {
                            Icon(
                                painterResource(if (resume) R.drawable.ic_play_arrow else R.drawable.ic_pause),
                                contentDescription = stringResource(
                                    if (resume) R.string.downloads_resume_all else R.string.downloads_pause_all,
                                ),
                            )
                        }
                    }
                    if (state.rows.isNotEmpty()) {
                        Box {
                            IconButton(onClick = { menu = true }) {
                                Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.downloads_more))
                            }
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.downloads_cancel_all)) },
                                    onClick = {
                                        menu = false
                                        confirmCancel = true
                                    },
                                )
                            }
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
            )
        },
    ) { padding ->
        val modifier = Modifier.fillMaxSize().padding(padding)
        if (state.loading) {
            Box(modifier)
        } else if (state.rows.isEmpty()) {
            LazyColumn(modifier, state = list) {
                item {
                    EmptyState(
                        icon = R.drawable.ic_download,
                        title = stringResource(R.string.downloads_empty_title),
                        text = stringResource(R.string.downloads_empty_text),
                    )
                }
                if (state.usedBytes > 0) item { StorageLine(state.usedBytes) }
            }
        } else {
            Queue(state, list, modifier, onOpen, onCancel, onRetry, onCheck, onMove)
        }
    }

    if (confirmCancel && state.rows.isNotEmpty()) {
        val count = state.rows.size
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(pluralStringResource(R.plurals.downloads_cancel_all_title, count, count)) },
            text = { Text(stringResource(R.string.downloads_cancel_all_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmCancel = false
                        onCancelAll()
                    },
                ) { Text(stringResource(R.string.downloads_cancel_all), color = colors.error) }
            },
            dismissButton = { AccentTextButton(stringResource(R.string.downloads_keep), { confirmCancel = false }) },
        )
    }
}

/** A drag in progress: the row and its place among the waiting rows. */
private data class Drag(val id: Long, val from: Int, val to: Int)

@Composable
private fun Queue(
    state: DownloadsUiState,
    list: LazyListState,
    modifier: Modifier,
    onOpen: (DownloadRow) -> Unit,
    onCancel: (DownloadRow) -> Unit,
    onRetry: (DownloadRow) -> Unit,
    onCheck: (DownloadRow) -> Unit,
    onMove: (DownloadRow, Int) -> Unit,
) {
    var drag by remember { mutableStateOf<Drag?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableMapOf<Long, Int>() }
    LazyColumn(modifier.testTag("downloads_queue"), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
        state.sections.forEach { section ->
            item(key = section.kind.name) {
                Text(
                    stringResource(section.kind.header),
                    style = MaterialTheme.typography.titleSmall,
                    color = ComiclyTheme.colors.accentText,
                    modifier = Modifier
                        .padding(start = 32.dp, end = 32.dp, top = 12.dp, bottom = 8.dp)
                        .semantics { heading() },
                )
            }
            // While dragging, the waiting rows show the order they would have.
            val current = drag
            val rows = if (section.kind == SectionKind.WAITING && current != null && current.from in section.rows.indices) {
                section.rows.toMutableList().apply { add(current.to.coerceIn(0, lastIndex), removeAt(current.from)) }
            } else {
                section.rows
            }
            itemsIndexed(rows, key = { _, row -> row.item.id }) { index, row ->
                val id = row.item.id
                val dragging = current?.id == id
                val movable = section.kind == SectionKind.WAITING
                val top = if (index == 0) 24.dp else 0.dp
                val bottom = if (index == rows.lastIndex) 24.dp else 0.dp
                QueueRow(
                    row = row,
                    waitingForNetwork = state.waitingForNetwork,
                    moveUp = if (movable && index > 0) ({ onMove(row, -1) }) else null,
                    moveDown = if (movable && index < rows.lastIndex) ({ onMove(row, 1) }) else null,
                    onOpen = { onOpen(row) },
                    onCancel = { onCancel(row) },
                    onRetry = { onRetry(row) },
                    onCheck = { onCheck(row) },
                    modifier = Modifier
                        .onSizeChanged { heights[id] = it.height }
                        .zIndex(if (dragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (dragging) dragOffset else 0f
                            shadowElevation = if (dragging) 8f else 0f
                        }
                        .padding(start = 16.dp, end = 16.dp, bottom = 2.dp)
                        .clip(RoundedCornerShape(top, top, bottom, bottom)),
                    handle = if (!movable) {
                        Modifier
                    } else {
                        // Read when used: restarting the gesture on a queue change would strand the drag.
                        val latest by rememberUpdatedState(section.rows)
                        Modifier.pointerInput(id) {
                            var waiting = emptyList<DownloadRow>()
                            detectDragGesturesAfterLongPress(
                                onDragStart = {
                                    waiting = latest
                                    val from = waiting.indexOfFirst { it.item.id == id }
                                    if (from >= 0) drag = Drag(id, from, from)
                                    dragOffset = 0f
                                },
                                onDragEnd = {
                                    drag?.let { if (it.to != it.from) waiting.getOrNull(it.from)?.let { row -> onMove(row, it.to - it.from) } }
                                    drag = null
                                },
                                onDragCancel = { drag = null },
                                onDrag = drag@{ change, amount ->
                                    change.consume()
                                    dragOffset += amount.y
                                    val now = drag ?: return@drag
                                    val height = (heights[id] ?: return@drag).toFloat()
                                    val step = when {
                                        dragOffset > height / 2 && now.to < waiting.lastIndex -> 1
                                        dragOffset < -height / 2 && now.to > 0 -> -1
                                        else -> return@drag
                                    }
                                    // Without this the list follows a moved first row.
                                    list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                                    drag = now.copy(to = now.to + step)
                                    dragOffset -= step * height
                                },
                            )
                        }
                    },
                )
            }
        }
        if (state.usedBytes > 0) item(key = "used") { StorageLine(state.usedBytes) }
    }
}

@Composable
private fun StorageLine(bytes: Long) {
    Text(
        stringResource(R.string.downloads_used, formatBytes(bytes)),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(16.dp),
    )
}

@Composable
private fun QueueRow(
    row: DownloadRow,
    waitingForNetwork: Boolean,
    moveUp: (() -> Unit)?,
    moveDown: (() -> Unit)?,
    onOpen: () -> Unit,
    onCancel: () -> Unit,
    onRetry: () -> Unit,
    onCheck: () -> Unit,
    modifier: Modifier = Modifier,
    handle: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val item = row.item
    val chapter = chapterLabel(item).text()
    val heading = stringResource(R.string.downloads_row_title, item.title, chapter)
    // A long title must not cut off the chapter number: it then gets a line of its own.
    var split by remember(heading) { mutableStateOf(false) }
    val upLabel = stringResource(R.string.downloads_move_up)
    val downLabel = stringResource(R.string.downloads_move_down)
    val actions = buildList {
        moveUp?.let { add(CustomAccessibilityAction(upLabel) { it(); true }) }
        moveDown?.let { add(CustomAccessibilityAction(downLabel) { it(); true }) }
    }
    Row(
        modifier
            .fillMaxWidth()
            .background(colors.surfaceContainer)
            .clickable(onClick = onOpen)
            .then(handle)
            .testTag("download_${item.id}")
            .semantics { customActions = actions }
            .heightIn(min = 72.dp)
            .padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CoverImage(item.sourceId, row.coverUrl, Modifier.size(40.dp, 58.dp).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(
                if (split) item.title else heading,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (it.hasVisualOverflow) split = true },
            )
            if (split) Text(chapter, style = MaterialTheme.typography.bodyLarge)
            LanguageLine(item.sourceId, item.mangaKey, Modifier.padding(top = 2.dp)) {
                Text(
                    detailOf(item, waitingForNetwork).text(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (item.state == DownloadState.FAILED) colors.error else colors.onSurfaceVariant,
                )
            }
            if (row.running) {
                val total = item.pageCount?.toInt() ?: 0
                val bar = Modifier.fillMaxWidth().padding(top = 8.dp)
                if (total > 0) {
                    LinearProgressIndicator(progress = { item.pagesDone.toInt() / total.toFloat() }, modifier = bar)
                } else {
                    LinearProgressIndicator(modifier = bar)
                }
            }
            if (item.isChallenge) {
                AccentTextButton(stringResource(R.string.downloads_check), onCheck, Modifier.offset(x = (-12).dp))
            }
        }
        Row {
            if (item.state == DownloadState.FAILED && !item.isChallenge) {
                IconButton(onClick = onRetry) {
                    Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.downloads_retry_cd, heading))
                }
            }
            IconButton(onClick = onCancel) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.downloads_cancel_cd, heading))
            }
        }
    }
}
