package app.comicly.ui.reader

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.comicly.upscale.ScreenMotion
import kotlinx.coroutines.flow.drop
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.ReadingMode
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** One piece of the strip. A loaded page is several when it is tall, so far-off parts need no memory. */
internal sealed interface StripItem {
    val key: String

    /** The page this belongs to; the end block counts as the last one. */
    val page: Int

    /** Height in pixels when it is known before it is laid out. */
    val height: Int?

    /** Room above the first page, so that it doesn't start under the reader's bar or the camera. */
    data class Top(override val height: Int) : StripItem {
        override val key get() = "top"
        override val page get() = 0
    }

    data class Piece(override val page: Int, val row: Int, val rows: List<IntRect>, val size: IntSize, override val height: Int, val gap: Int) : StripItem {
        override val key get() = "$page-$row"
    }

    /** Not loaded yet (or failed): holds an estimated place. */
    data class Waiting(override val page: Int, override val height: Int, val gap: Int) : StripItem {
        override val key get() = "$page-0"
    }

    data class Text(override val page: Int, val text: String) : StripItem {
        override val key get() = "$page-0"
        override val height get() = null
    }

    data class End(override val page: Int) : StripItem {
        override val key get() = "end"
        override val height get() = null
    }
}

/** [partOf]: what of a loaded page is shown, in its own pixels. */
internal fun stripItems(state: ReaderState, partOf: (Int) -> IntRect?, known: List<IntSize>, width: Int, gap: Int, top: Int = 0): List<StripItem> = buildList {
    val estimate = estimatedHeight(known, width)
    if (top > 0 && state.pages.isNotEmpty()) add(StripItem.Top(top))
    state.pages.forEachIndexed { index, page ->
        val part = partOf(index)
        val size = part?.size
        val space = if (index < state.pages.lastIndex) gap else 0
        when {
            page.url == null -> add(StripItem.Text(index, page.text.orEmpty()))
            size == null -> add(StripItem.Waiting(index, estimate, space))
            else -> {
                val rows = tileRows(part, 1)
                val edges = rowEdges(rows, width.toFloat() * size.height / size.width)
                rows.indices.forEach { r ->
                    add(StripItem.Piece(index, r, rows, size, (edges[r + 1] - edges[r]).coerceAtLeast(1), if (r == rows.lastIndex) space else 0))
                }
            }
        }
    }
    if (state.pages.isNotEmpty()) add(StripItem.End(state.pages.lastIndex))
}

/**
 * Where to put the list when a page above or on the screen's top edge got its real height: the
 * pages below it must not move. Returns the item and the offset into it, or null when the list
 * keeps its place by itself.
 */
internal fun keepBelow(old: List<StripItem>, new: List<StripItem>, first: Int, offset: Int, viewport: Int): Pair<Int, Int>? {
    val before = old.getOrNull(first) ?: return null
    if (before !is StripItem.Waiting || offset <= 0) return null
    val start = new.indexOfFirst { it.key == before.key }
    if (start < 0 || new[start] is StripItem.Waiting) return null
    val bottom = before.height + before.gap - offset
    if (bottom >= viewport) return null
    var hidden = new.drop(start).takeWhile { it.page == before.page }.sumOf { it.total } - bottom
    if (hidden <= 0) return start to 0
    var index = start
    while (index < new.lastIndex && hidden >= new[index].total) hidden -= new[index++].total
    return index to hidden
}

private val StripItem.total: Int
    get() = when (this) {
        is StripItem.Piece -> height + gap
        is StripItem.Waiting -> height + gap
        else -> 0
    }

private val MaxWidth = 900.dp

/** Vertical and long strip: every page under the other, then the end-of-chapter block. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun StripReader(
    state: ReaderState,
    vm: ReaderViewModel,
    controls: PageControlsHolder,
    surround: Surround,
    onTurn: () -> Unit,
    end: @Composable (Modifier) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
    val density = LocalDensity.current
    val width = minOf(constraints.maxWidth, with(density) { MaxWidth.roundToPx() })
    val viewport = constraints.maxHeight
    val gap = if (state.mode == ReadingMode.VERTICAL || state.settings?.readerStripGaps == true) with(density) { 12.dp.roundToPx() } else 0
    val store = vm.store
    val current by rememberUpdatedState(state)

    val top = WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).getTop(density) + with(density) { 64.dp.roundToPx() }

    val items by remember(state.pages, state.generation, width, gap, top) {
        derivedStateOf { stripItems(current, store::part, store.sizes, width, gap, top) }
    }
    val list = remember(state.generation) {
        LazyListState(
            firstVisibleItemIndex = items.indexOfFirst { it.page == vm.page.value }.coerceAtLeast(0),
        )
    }
    val zoom = remember(state.generation) { ZoomState(rightToLeft = false) }
    val size = Size(constraints.maxWidth.toFloat(), viewport.toFloat())
    SideEffect { zoom.layout(size, size) }
    val scope = rememberCoroutineScope()
    val turned by rememberUpdatedState(onTurn)
    val latest by rememberUpdatedState(items)

    val shown = remember(list) { arrayOf(items) }
    SideEffect {
        val old = shown[0]
        if (old !== items) {
            keepBelow(old, items, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, viewport)
                ?.let { (index, offset) -> list.requestScrollToItem(index, offset) }
            shown[0] = items
        }
    }

    // The page on screen is the last one that starts above the middle. Counts once the user
    // scrolled, so opening a chapter or using the slider doesn't slide on to the next page.
    var scrolled by remember(list) { mutableStateOf(false) }
    LaunchedEffect(list) {
        snapshotFlow {
            val info = list.layoutInfo
            when {
                !scrolled || info.visibleItemsInfo.isEmpty() -> null
                !list.canScrollForward && list.canScrollBackward -> current.pages.lastIndex
                else -> info.visibleItemsInfo.lastOrNull { it.offset <= viewport / 2 }?.let { latest.getOrNull(it.index)?.page }
            }
        }.collect { if (it != null) vm.report(it) }
    }
    // Fingers, a mouse wheel and a screen reader's scroll action; not the slider's jump.
    val jumping = remember(list) { booleanArrayOf(false) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect {
            if (it && !jumping[0]) {
                scrolled = true
                turned()
            }
        }
    }

    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.drop(1).collect { ScreenMotion.moved() }
    }

    DisposableEffect(list) {
        fun move(direction: Int) {
            turned()
            scrolled = true
            when {
                direction > 0 && !list.canScrollForward -> vm.nextChapter()
                direction < 0 && !list.canScrollBackward -> vm.previousChapterEnd()
                else -> scope.launch { list.animateScrollBy(direction * viewport * 0.85f) }
            }
        }
        val mine = object : PageControls {
            override fun forward() = move(1)
            override fun back() = move(-1)
            override fun goTo(page: Int) {
                scrolled = false
                vm.report(page)
                scope.launch {
                    jumping[0] = true
                    try {
                        list.scrollToItem(latest.indexOfFirst { it.page == page }.coerceAtLeast(0))
                    } finally {
                        jumping[0] = false
                    }
                }
            }
            override fun zoomAt(position: Offset) = zoom.toggle(position)
            override fun pageAt(position: Offset): Int? {
                val y = (position.y - zoom.offset.y) / zoom.scale
                val item = list.layoutInfo.visibleItemsInfo.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return null
                return latest.getOrNull(item.index)?.takeIf { it is StripItem.Piece }?.page
            }
        }
        controls.current = mine
        onDispose { if (controls.current === mine) controls.current = null }
    }

    val threshold = with(density) { 72.dp.toPx() }
    val pull = remember(list) {
        EdgePull(
            threshold,
            vertical = true,
            backSign = 1f,
            // The list is drawn scaled, so its pixels are bigger than the screen's.
            before = { left -> left - zoom.panBy(Offset(0f, left * zoom.scale)).y / zoom.scale },
            onBack = vm::previousChapterEnd,
            onForward = vm::nextChapter,
        )
    }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(zoom) { detectStripGestures(zoom) }
            .edgePull(pull)
            .graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0f)
                scaleX = zoom.scale
                scaleY = zoom.scale
                translationX = zoom.offset.x
                translationY = zoom.offset.y
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            state = list,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            // Pages just off the screen are loaded and decoded before they scroll in.
            cacheWindow = remember { LazyLayoutCacheWindow(aheadFraction = 1f, behindFraction = 0.5f) },
        ) {
            items(items, key = { it.key }, contentType = { it::class }) { item ->
                when (item) {
                    is StripItem.Top -> Spacer(Modifier.pixels(width, item.height, 0))
                    is StripItem.Piece -> PieceView(item, store, width, surround)
                    is StripItem.Waiting -> WaitingView(item, store, width, surround)
                    is StripItem.Text -> TextPage(item.text, surround)
                    is StripItem.End -> Box(Modifier.fillMaxWidth().fillParentMaxHeight(0.7f), contentAlignment = Alignment.Center) { end(Modifier) }
                }
            }
        }
    }
}

/** Exactly [width] by [height] pixels, with [below] empty ones under it: neighbours must touch. */
private fun Modifier.pixels(width: Int, height: Int, below: Int) = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(width, height + below) { placeable.place(0, 0) }
}

@Composable
private fun PieceView(item: StripItem.Piece, store: PageStore, width: Int, surround: Surround) {
    var broken by remember(item.page, item.row) { mutableStateOf(false) }
    val pieces by rememberPieces(store, item.page, item.rows[item.row], width.toFloat()) { broken = true }
    val name = stringResource(R.string.reader_page, item.page + 1)
    Box(
        Modifier
            .pixels(width, item.height, item.gap)
            .then(if (item.row == 0) Modifier.semantics { contentDescription = name } else Modifier)
            .drawBehind {
                val edges = rowEdges(pieces.rows, size.height)
                pieces.bitmaps.forEachIndexed { i, bitmap ->
                    if (bitmap != null) {
                        drawImage(
                            bitmap,
                            srcSize = IntSize(bitmap.width, bitmap.height),
                            dstOffset = IntOffset(0, edges[i]),
                            dstSize = IntSize(size.width.roundToInt(), edges[i + 1] - edges[i]),
                            filterQuality = FilterQuality.High,
                        )
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (broken && item.row == 0) PageFailed(surround, onRetry = { store.reload(item.page) })
    }
}

@Composable
private fun WaitingView(item: StripItem.Waiting, store: PageStore, width: Int, surround: Surround) {
    LaunchedEffect(item.page) { store.want(item.page) }
    Box(Modifier.pixels(width, item.height, item.gap), contentAlignment = Alignment.Center) {
        if (store.load(item.page) is PageLoad.Failed) {
            PageFailed(surround, onRetry = { store.reload(item.page) })
        } else {
            PageWaiting(item.page, surround)
        }
    }
}

/** Two fingers zoom the strip; while it is zoomed one finger also moves it sideways, and the list scrolls. */
private suspend fun PointerInputScope.detectStripGestures(zoom: ZoomState) = awaitEachGesture {
    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    do {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val pressed = event.changes.filter { it.pressed }
        if (pressed.size > 1) {
            val centroid = event.calculateCentroid()
            if (centroid != Offset.Unspecified) {
                zoom.zoomBy(event.calculateZoom(), centroid)
                zoom.panBy(event.calculatePan())
            }
            event.changes.forEach { it.consume() }
        } else if (zoom.isZoomed && pressed.size == 1) {
            zoom.panBy(Offset(pressed.first().positionChange().x, 0f))
        }
    } while (pressed.isNotEmpty())
}
