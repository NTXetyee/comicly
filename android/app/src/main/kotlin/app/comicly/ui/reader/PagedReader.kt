package app.comicly.ui.reader

import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.PageScaling
import app.comicly.core.ReadingMode
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import app.comicly.upscale.ScreenMotion
import kotlinx.coroutines.launch

/** What taps, keys and the slider do to the pages, whichever mode shows them. */
interface PageControls {
    fun forward()
    fun back()
    fun goTo(page: Int)
    fun zoomAt(position: Offset)

    /** The page under a position, for the page menu. */
    fun pageAt(position: Offset): Int?
}

/** Lets the reader's bars and taps reach the pages on screen. */
class PageControlsHolder {
    var current: PageControls? = null
}

private const val TURN_MS = 180

/** Right to left and left to right: one page or spread at a time, then the end-of-chapter page. */
@Composable
fun PagedReader(
    state: ReaderState,
    vm: ReaderViewModel,
    controls: PageControlsHolder,
    surround: Surround,
    /** The user started turning (not the slider). */
    onTurn: () -> Unit,
    end: @Composable (Modifier) -> Unit,
) {
    val rightToLeft = state.mode == ReadingMode.RIGHT_TO_LEFT
    val spreads = state.spreads
    val latest = rememberUpdatedState(spreads)
    val pager = remember(state.generation, rightToLeft) {
        PagerState(currentPage = state.spreadOf(vm.page.value)) { latest.value.size + 1 }
    }
    val zooms = remember(pager) { HashMap<Int, ZoomState>() }
    val scope = rememberCoroutineScope()
    val turned by rememberUpdatedState(onTurn)
    // Turns started by a tap or key that are still sliding. The pager would take a touch on it as a catch,
    // and a second quick tap would be lost.
    var turning by remember(pager) { mutableIntStateOf(0) }

    // Pages paired differently (the window turned, a wide page showed up): stay on the same page.
    val shown = remember(pager) { arrayOf(spreads) }
    SideEffect {
        val old = shown[0]
        if (old != spreads) {
            val index = pager.currentPage
            val target = old.getOrNull(index)?.let { state.spreadOf(it.first) } ?: spreads.size
            if (target != index) pager.requestScrollToPage(target)
            shown[0] = spreads
        }
    }
    LaunchedEffect(pager) {
        snapshotFlow { latest.value.getOrNull(pager.currentPage)?.last }.filterNotNull().distinctUntilChanged().collect(vm::report)
    }
    LaunchedEffect(pager) {
        snapshotFlow { pager.currentPage to pager.currentPageOffsetFraction }.drop(1).collect { ScreenMotion.moved() }
    }
    LaunchedEffect(pager) {
        pager.interactionSource.interactions.collect { if (it is DragInteraction.Start) turned() }
    }

    DisposableEffect(pager) {
        fun turn(by: Int) {
            turned()
            // From where a turn still running will end, so quick taps count.
            val target = pager.targetPage + by
            when {
                target < 0 -> vm.previousChapterEnd()
                target > latest.value.size -> vm.nextChapter()
                else -> scope.launch {
                    turning++
                    try {
                        pager.animateScrollToPage(target, animationSpec = tween(TURN_MS))
                    } finally {
                        turning--
                    }
                }
            }
        }
        val mine = object : PageControls {
            override fun forward() = turn(1)
            override fun back() = turn(-1)
            override fun goTo(page: Int) {
                scope.launch { pager.scrollToPage(latest.value.indexOfFirst { page in it }.coerceAtLeast(0)) }
            }
            override fun zoomAt(position: Offset) {
                zooms[pager.currentPage]?.toggle(position)
            }
            override fun pageAt(position: Offset): Int? {
                val spread = latest.value.getOrNull(pager.currentPage) ?: return null
                val second = spread.second ?: return spread.first
                val onRight = position.x > pager.layoutInfo.viewportSize.width / 2
                return if (onRight == rightToLeft) spread.first else second
            }
        }
        controls.current = mine
        onDispose { if (controls.current === mine) controls.current = null }
    }

    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    val pull = remember(pager) {
        EdgePull(
            threshold,
            vertical = false,
            backSign = if (rightToLeft) -1f else 1f,
            onBack = vm::previousChapterEnd,
            onForward = vm::nextChapter,
        )
    }
    // Left and right are the reading mode's here, not those of the phone's language.
    val direction = LocalLayoutDirection.current
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        HorizontalPager(
            state = pager,
            reverseLayout = rightToLeft,
            beyondViewportPageCount = 1,
            userScrollEnabled = turning == 0,
            key = { index -> spreads.getOrNull(index)?.first ?: "end" },
            modifier = Modifier
                .fillMaxSize()
                .edgePull(pull),
        ) { index ->
            val spread = spreads.getOrNull(index)
            if (spread == null) {
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { end(Modifier) }
                }
            } else {
                val zoom = remember(spread, rightToLeft) { ZoomState(rightToLeft) }
                DisposableEffect(index, zoom) {
                    zooms[index] = zoom
                    onDispose { if (zooms[index] === zoom) zooms.remove(index) }
                }
                val settled = pager.settledPage == index
                LaunchedEffect(settled) { if (!settled) zoom.reset() }
                SpreadView(spread, state, vm.store, zoom, surround)
            }
        }
    }
}

@Composable
private fun SpreadView(spread: Spread, state: ReaderState, store: PageStore, zoom: ZoomState, surround: Surround) {
    val pages = remember(spread) { listOfNotNull(spread.first, spread.second) }
    val text = state.pages.getOrNull(spread.first)?.takeIf { it.url == null }
    if (text != null) {
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
            TextPage(text.text.orEmpty(), surround)
        }
        return
    }
    LaunchedEffect(pages) { pages.forEach(store::want) }
    val loads = pages.map { store.load(it) }
    val failed = pages.filterIndexed { i, _ -> loads[i] is PageLoad.Failed }
    when {
        failed.isNotEmpty() -> PageFailed(surround, onRetry = { failed.forEach(store::reload) }, Modifier.fillMaxSize())
        loads.any { it !is PageLoad.Ready } -> PageWaiting(spread.first, surround, Modifier.fillMaxSize())
        else -> LoadedSpread(pages, loads.map { it as PageLoad.Ready }, state, store, zoom, surround)
    }
}

/** Past this zoom the page is decoded again at its full size, if it was decoded smaller. */
private const val SHARP_ZOOM = 1.4f

@Composable
private fun LoadedSpread(pages: List<Int>, loads: List<PageLoad.Ready>, state: ReaderState, store: PageStore, zoom: ZoomState, surround: Surround) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val sizes = loads.map { it.part.size }
        val bands = spreadBands(loads.map { it.size }, loads.map { it.part })
        val height = spreadHeight(sizes, viewport, state.settings?.readerScaling ?: PageScaling.FIT_SCREEN, bands)
        val rects = remember(sizes, bands, height, state.mode) { spreadRects(sizes, height, state.mode == ReadingMode.RIGHT_TO_LEFT, bands) }
        val content = Size(rects.maxOf { it.right }, height)
        SideEffect { zoom.layout(content, viewport) }
        val sharp by remember(zoom) { derivedStateOf { zoom.scale > SHARP_ZOOM } }
        var broken by remember(sizes) { mutableStateOf(false) }
        if (broken) {
            PageFailed(surround, onRetry = { pages.forEach(store::reload) }, Modifier.fillMaxSize())
            return@BoxWithConstraints
        }

        val pieces = pages.mapIndexed { i, page ->
            key(page) {
                rememberPieces(store, page, loads[i].part, rects[i].width * if (sharp) ZoomState.MAX_ZOOM else 1f) { broken = true }
            }
        }
        val scope = rememberCoroutineScope()
        val name = pages.map { stringResource(R.string.reader_page, it + 1) }.joinToString(", ")
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(zoom) { detectPageGestures(zoom, scope) }
                .semantics { contentDescription = name }
                .drawBehind {
                    val offset = zoom.offset
                    val scale = zoom.scale
                    withTransform({
                        translate(offset.x, offset.y)
                        scale(scale, scale, Offset.Zero)
                    }) {
                        rects.forEachIndexed { i, rect ->
                            val shown = pieces[i].value
                            val edges = rowEdges(shown.rows, rect.height)
                            shown.bitmaps.forEachIndexed { r, bitmap ->
                                if (bitmap != null) {
                                    drawImage(
                                        bitmap,
                                        srcSize = IntSize(bitmap.width, bitmap.height),
                                        dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt() + edges[r]),
                                        dstSize = IntSize(rect.width.roundToInt(), edges[r + 1] - edges[r]),
                                        filterQuality = FilterQuality.High,
                                    )
                                }
                            }
                        }
                    }
                },
        )
    }
}
