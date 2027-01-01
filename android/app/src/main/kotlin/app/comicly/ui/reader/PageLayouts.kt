package app.comicly.ui.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import app.comicly.core.PageLayout
import app.comicly.core.PageScaling
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the paged modes show at once: one page, or two side by side. */
data class Spread(val first: Int, val second: Int? = null) {
    val last: Int get() = second ?: first
    operator fun contains(page: Int) = page == first || page == second
}

/**
 * Pairs pages: the first page (cover) alone, then two by two. A page in [alone] (wide, or text)
 * stands alone, and so does the page before it.
 */
fun buildSpreads(count: Int, doublePage: Boolean, alone: Set<Int>): List<Spread> = buildList {
    var i = 0
    while (i < count) {
        val pair = doublePage && i > 0 && i + 1 < count && i !in alone && i + 1 !in alone
        add(Spread(i, if (pair) i + 1 else null))
        i += if (pair) 2 else 1
    }
}

/** Two pages side by side: Settings › Page layout, and for Auto a window with room for two. */
fun PageLayout.isDouble(roomForTwo: Boolean): Boolean = when (this) {
    PageLayout.SINGLE -> false
    PageLayout.DOUBLE -> true
    PageLayout.AUTO -> roomForTwo
}

/** Height a page of a spread is drawn at. Pages of a spread share it; widths follow their own proportions. */
fun spreadHeight(pages: List<IntSize>, viewport: Size, scaling: PageScaling, bands: List<Band> = pages.map { Band.Full }): Float {
    val aspect = pages.indices.sumOf { pages[it].width.toDouble() / pages[it].height * bands[it].height }.toFloat()
    return when (scaling) {
        PageScaling.FIT_WIDTH -> viewport.width / aspect
        PageScaling.FIT_HEIGHT -> viewport.height
        PageScaling.ORIGINAL -> pages.indices.maxOf { pages[it].height / bands[it].height }
        PageScaling.FIT_SCREEN -> min(viewport.height, viewport.width / aspect)
    }
}

/** What a page takes of its spread's height, both from 0 to 1. */
data class Band(val top: Float, val height: Float) {
    companion object {
        val Full = Band(0f, 1f)
    }
}

/** Two pages without their margins keep one scale and stand as they stood on the paper. */
fun spreadBands(sizes: List<IntSize>, parts: List<IntRect>): List<Band> {
    if (parts.size < 2) return parts.map { Band.Full }
    val tops = parts.indices.map { parts[it].top.toFloat() / sizes[it].height }
    val bottoms = parts.indices.map { parts[it].bottom.toFloat() / sizes[it].height }
    val from = tops.min()
    val all = bottoms.max() - from
    return parts.indices.map { Band((tops[it] - from) / all, (bottoms[it] - tops[it]) / all) }
}

/** Where each page of a spread goes, left to right, in a box that starts at 0,0. */
fun spreadRects(pages: List<IntSize>, height: Float, rightToLeft: Boolean, bands: List<Band> = pages.map { Band.Full }): List<Rect> {
    var x = 0f
    val placed = (if (rightToLeft) pages.indices.reversed() else pages.indices).map { i ->
        val top = height * bands[i].top
        val tall = height * bands[i].height
        val width = tall * pages[i].width / pages[i].height
        Rect(x, top, x + width, top + tall).also { x += width }
    }
    return if (rightToLeft) placed.reversed() else placed
}

/**
 * The strips a page's image is decoded and drawn in. Long strip pages can be 15000 px tall, more
 * than a phone's GPU takes in one piece, and only the strips near the screen need memory.
 */
fun tileRows(size: IntSize): List<IntRect> = tileRows(IntRect(0, 0, size.width, size.height), 1)

/** The strips of an [area] of the page whose image is [scale] times as large as the page. */
fun tileRows(area: IntRect, scale: Int): List<IntRect> {
    if (area.height * scale <= MAX_TILE) return listOf(area)
    // Whole numbers of the pixels that a smaller decode joins, or the strips wouldn't meet exactly.
    val tile = TILE / scale / 16 * 16
    return List((area.height + tile - 1) / tile) {
        IntRect(area.left, area.top + it * tile, area.right, min(area.bottom, area.top + (it + 1) * tile))
    }
}

private const val MAX_TILE = 3072
private const val TILE = 2048

/** The largest power of two that still leaves the image at least as sharp as it is drawn. */
fun sampleFor(size: IntSize, drawnWidth: Float): Int {
    var sample = 1
    while (size.width / (sample * 2) >= drawnWidth) sample *= 2
    // Whatever the zoom, stay within what a GPU texture and memory allow.
    while (size.width / sample > MAX_WIDTH || size.width.toLong() / sample * (size.height / sample) > MAX_PIXELS) sample *= 2
    return sample
}

private const val MAX_WIDTH = 4096
private const val MAX_PIXELS = 24_000_000L

/** Where the strips of an area start and end when it is drawn [drawnHeight] tall: whole pixels, so neighbours touch. */
fun rowEdges(rows: List<IntRect>, drawnHeight: Float): List<Int> {
    val top = rows.first().top
    val height = rows.last().bottom - top
    return listOf(0) + rows.map { ((it.bottom - top).toFloat() / height * drawnHeight).roundToInt() }
}

/** Where content of a size sits in a viewport: centred when smaller, never leaving a gap when bigger. */
fun clampOffset(offset: Offset, content: Size, viewport: Size): Offset {
    fun axis(value: Float, content: Float, viewport: Float) =
        if (content <= viewport) (viewport - content) / 2 else value.coerceIn(viewport - content, 0f)
    return Offset(axis(offset.x, content.width, viewport.width), axis(offset.y, content.height, viewport.height))
}

/** The offset after scaling by [factor] so that the point under [centroid] stays there. */
fun zoomOffset(offset: Offset, centroid: Offset, factor: Float): Offset = centroid - (centroid - offset) * factor

/** Average height of a page at a width, from the pages known so far (a manga page's 3:2 until then). */
fun estimatedHeight(known: Collection<IntSize>, width: Int): Int {
    val ratio = if (known.isEmpty()) 1.5f else known.sumOf { it.height.toDouble() / it.width }.toFloat() / known.size
    return max(1, (width * ratio).roundToInt())
}
