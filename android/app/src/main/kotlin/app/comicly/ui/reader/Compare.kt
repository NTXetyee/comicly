package app.comicly.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.ReaderBackground
import app.comicly.core.UpscaleModel
import app.comicly.ui.upscale.displayName
import kotlin.math.roundToInt

/** Taller than this is a strip: it fills the width and is moved up and down, instead of a thin line. */
private const val STRIP = 2.5f

/** Past this zoom both images are decoded again, sharper. */
private const val SHARP = 1.4f

/**
 * R8: the page's own file and its upscaled version, at the same place and size, with a divider to
 * drag between them. Pinch and double-tap zoom as in the reader; zoomed, a drag moves the page and
 * only the divider's handle moves the divider.
 */
@Composable
fun CompareView(page: Int, store: PageStore, model: UpscaleModel?, onClose: () -> Unit) {
    val original = store.load(page) as? PageLoad.Ready
    val upscaled = store.image(page)?.takeIf { store.isUpscaled(page) }
    // Upscaling changed, or the page is gone: nothing left to compare.
    val gone = original == null || upscaled == null || model == null
    LaunchedEffect(gone) { if (gone) onClose() }
    if (original == null || upscaled == null || model == null) return
    BackHandler(onBack = onClose)
    val surround = surroundOf(ReaderBackground.BLACK)
    var split by rememberSaveable { mutableFloatStateOf(0.5f) }
    val factor = (upscaled.size.width / original.size.width).coerceAtLeast(1)

    BoxWithConstraints(Modifier.fillMaxSize().background(surround.color).testTag("compare")) {
        val width = constraints.maxWidth.toFloat()
        val viewport = Size(width, constraints.maxHeight.toFloat())
        val aspect = original.size.height.toFloat() / original.size.width
        val content = if (aspect > STRIP) {
            Size(width, width * aspect)
        } else {
            val height = minOf(viewport.height, width * aspect)
            Size(height / aspect, height)
        }
        val zoom = remember(page) { ZoomState(rightToLeft = false) }
        SideEffect { zoom.layout(content, viewport) }
        val sharp by remember(zoom) { derivedStateOf { zoom.scale > SHARP } }
        val drawnWidth = content.width * if (sharp) ZoomState.MAX_ZOOM else 1f
        val rows = remember(original.size, factor) { tileRows(IntRect(0, 0, original.size.width, original.size.height), factor) }
        val before by rememberRows(store, page, original, rows, 1, drawnWidth, onClose)
        val after by rememberRows(store, page, upscaled, rows, factor, drawnWidth, onClose)
        val scope = rememberCoroutineScope()
        val name = stringResource(R.string.upscale_compare_page, page + 1)
        val line = surround.accent

        fun move(to: Float) {
            split = to.coerceIn(0f, 1f)
        }

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(zoom) { detectTapGestures(onDoubleTap = zoom::toggle) }
                // Gets what the zoom gestures leave: a drag on a page that can't move.
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        move(change.position.x / size.width)
                    }
                }
                .pointerInput(zoom) { detectPageGestures(zoom, scope) }
                .semantics { contentDescription = name }
                .drawBehind {
                    fun draw(pieces: List<ImageBitmap?>) = withTransform({
                        translate(zoom.offset.x, zoom.offset.y)
                        scale(zoom.scale, zoom.scale, Offset.Zero)
                    }) { drawRows(rows, pieces, content) }
                    val x = size.width * split
                    clipRect(right = x) { draw(before) }
                    clipRect(left = x) { draw(after) }
                    drawRect(line, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
                },
        )

        val divider = stringResource(R.string.upscale_compare_divider)
        val state = stringResource(R.string.upscale_compare_state, (split * 100).roundToInt())
        Box(
            Modifier
                .offset { IntOffset((width * split - 24.dp.toPx()).roundToInt(), 0) }
                .width(48.dp)
                .fillMaxHeight()
                .testTag("compare_divider")
                .onKeyEvent {
                    val step = when (it.key) {
                        Key.DirectionLeft -> -0.05f
                        Key.DirectionRight -> 0.05f
                        else -> return@onKeyEvent false
                    }
                    if (it.type == KeyEventType.KeyDown) move(split + step)
                    true
                }
                .focusable()
                .semantics {
                    contentDescription = divider
                    stateDescription = state
                    progressBarRangeInfo = ProgressBarRangeInfo(split, 0f..1f)
                    setProgress {
                        move(it)
                        true
                    }
                }
                .pointerInput(width) {
                    detectHorizontalDragGestures { change, amount ->
                        change.consume()
                        move(split + amount / width)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(line), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ic_compare), contentDescription = null, tint = surround.color)
            }
        }

        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout)
                        .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .padding(start = 4.dp, end = 12.dp, top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, modifier = Modifier.clip(CircleShape).background(surround.color.copy(alpha = 0.7f))) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.upscale_compare_close), tint = surround.text)
            }
            Label(stringResource(R.string.upscale_compare_original), surround, Modifier.padding(start = 8.dp))
            Spacer(Modifier.weight(1f))
            Label(stringResource(R.string.upscale_compare_label, model.displayName, factor), surround, Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun Label(text: String, surround: Surround, modifier: Modifier) {
    Text(
        text,
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(surround.color.copy(alpha = 0.7f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        color = surround.text,
        style = MaterialTheme.typography.labelMedium,
    )
}

/** The strips of one image of the page; [rows] are in the page's own pixels, [factor] times smaller. */
@Composable
private fun rememberRows(
    store: PageStore,
    page: Int,
    image: PageLoad.Ready,
    rows: List<IntRect>,
    factor: Int,
    drawnWidth: Float,
    onFailed: () -> Unit,
): State<List<ImageBitmap?>> {
    val sample = sampleFor(image.size, drawnWidth)
    return produceState(List<ImageBitmap?>(rows.size) { null }, image, rows, sample) {
        rows.forEachIndexed { i, row ->
            val area = IntRect(row.left * factor, row.top * factor, row.right * factor, row.bottom * factor)
            val piece = store.decode(page, image, area, sample)
            if (piece == null) {
                onFailed()
                return@produceState
            }
            value = value.toMutableList().also { if (i < it.size) it[i] = piece }
        }
    }
}

private fun DrawScope.drawRows(rows: List<IntRect>, pieces: List<ImageBitmap?>, content: Size) {
    val edges = rowEdges(rows, content.height)
    pieces.forEachIndexed { i, bitmap ->
        if (bitmap != null && i < rows.size) {
            drawImage(
                bitmap,
                srcSize = IntSize(bitmap.width, bitmap.height),
                dstOffset = IntOffset(0, edges[i]),
                dstSize = IntSize(content.width.roundToInt(), edges[i + 1] - edges[i]),
                filterQuality = FilterQuality.High,
            )
        }
    }
}
