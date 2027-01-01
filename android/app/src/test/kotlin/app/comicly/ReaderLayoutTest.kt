package app.comicly

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import app.comicly.core.Page
import app.comicly.core.PageLayout
import app.comicly.core.PageScaling
import app.comicly.ui.reader.Band
import app.comicly.ui.reader.ReaderState
import app.comicly.ui.reader.Spread
import app.comicly.ui.reader.StripItem
import app.comicly.ui.reader.ZoomState
import app.comicly.ui.reader.buildSpreads
import app.comicly.ui.reader.isDouble
import app.comicly.ui.reader.keepBelow
import app.comicly.ui.reader.rowEdges
import app.comicly.ui.reader.sampleFor
import app.comicly.ui.reader.spreadBands
import app.comicly.ui.reader.spreadHeight
import app.comicly.ui.reader.spreadRects
import app.comicly.ui.reader.stripItems
import app.comicly.ui.reader.tileRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLayoutTest {
    private fun spreads(vararg pages: Pair<Int, Int?>) = pages.map { Spread(it.first, it.second) }

    @Test
    fun `spreads keep the first page and wide pages alone`() {
        assertEquals(spreads(0 to null, 1 to null, 2 to null), buildSpreads(3, false, emptySet()))
        assertEquals(spreads(0 to null, 1 to 2, 3 to 4, 5 to null), buildSpreads(6, true, emptySet()))
        // Page 3 is a double spread in one image: it stands alone, and so does page 2 before it.
        assertEquals(spreads(0 to null, 1 to 2, 3 to null, 4 to 5), buildSpreads(6, true, setOf(3)))
        assertEquals(spreads(0 to null, 1 to null, 2 to null, 3 to 4), buildSpreads(5, true, setOf(2)))
    }

    @Test
    fun `two pages follow the setting, and the window for Auto`() {
        assertTrue(PageLayout.AUTO.isDouble(roomForTwo = true))
        assertFalse(PageLayout.AUTO.isDouble(roomForTwo = false))
        assertFalse(PageLayout.SINGLE.isDouble(roomForTwo = true))
        assertTrue(PageLayout.DOUBLE.isDouble(roomForTwo = false))
    }

    @Test
    fun `scaling sizes a page to the screen`() {
        val screen = Size(1080f, 2400f)
        val page = listOf(IntSize(800, 1200))
        assertEquals(1620f, spreadHeight(page, screen, PageScaling.FIT_SCREEN), 0.5f)
        assertEquals(1620f, spreadHeight(page, screen, PageScaling.FIT_WIDTH), 0.5f)
        assertEquals(2400f, spreadHeight(page, screen, PageScaling.FIT_HEIGHT), 0.5f)
        assertEquals(1200f, spreadHeight(page, screen, PageScaling.ORIGINAL), 0.5f)
        // In landscape the height is what limits it.
        assertEquals(1080f, spreadHeight(page, Size(2400f, 1080f), PageScaling.FIT_SCREEN), 0.5f)
    }

    private val IntSize.whole get() = IntRect(0, 0, width, height)

    @Test
    fun `two pages without their margins keep one scale and stand level`() {
        val paper = IntSize(800, 1200)
        val parts = listOf(IntRect(100, 100, 700, 1100), IntRect(50, 200, 750, 1000))
        val bands = spreadBands(listOf(paper, paper), parts)
        assertEquals(0f, bands[0].top, 0.001f)
        assertEquals(0.1f, bands[1].top, 0.001f)
        assertEquals(0.8f, bands[1].height, 0.001f)
        val rects = spreadRects(parts.map { it.size }, 1000f, rightToLeft = false, bands)
        // One pixel of paper is as large on both.
        assertEquals(rects[0].width / parts[0].width, rects[1].width / parts[1].width, 0.001f)
        assertEquals(100f, rects[1].top, 0.5f)
        assertEquals(1000f, spreadHeight(parts.map { it.size }, Size(5000f, 1000f), PageScaling.FIT_SCREEN, bands), 0.5f)
        assertEquals(listOf(Band.Full), spreadBands(listOf(paper), parts.take(1)))
    }

    @Test
    fun `right to left puts the first page of a spread on the right`() {
        val pages = listOf(IntSize(800, 1200), IntSize(800, 1200))
        val rtl = spreadRects(pages, 1200f, rightToLeft = true)
        assertEquals(800f, rtl[0].left, 0.5f)
        assertEquals(0f, rtl[1].left, 0.5f)
        val ltr = spreadRects(pages, 1200f, rightToLeft = false)
        assertEquals(0f, ltr[0].left, 0.5f)
        assertEquals(800f, ltr[1].left, 0.5f)
    }

    @Test
    fun `tall pages are cut into rows that touch`() {
        assertEquals(1, tileRows(IntSize(800, 1200)).size)
        val size = IntSize(800, 15001)
        val rows = tileRows(size)
        assertEquals(IntRect(0, 0, 800, 2048), rows.first())
        assertEquals(15001, rows.last().bottom)
        rows.zipWithNext().forEach { (a, b) -> assertEquals(a.bottom, b.top) }
        val edges = rowEdges(rows, 1080f * 15001 / 800)
        assertEquals(rows.size + 1, edges.size)
        assertEquals(20251, edges.last())
    }

    @Test
    fun `decoding keeps pages sharp without wasting memory`() {
        assertEquals(1, sampleFor(IntSize(800, 1200), 1080f))
        assertEquals(1, sampleFor(IntSize(2000, 3000), 1080f))
        assertEquals(2, sampleFor(IntSize(3000, 4500), 1080f))
        // Zoomed in, the full size, as far as memory goes.
        assertEquals(1, sampleFor(IntSize(3000, 4500), 5400f))
        assertEquals(4, sampleFor(IntSize(10000, 15000), 5400f))
    }

    @Test
    fun `zoom keeps the point under the fingers and never shows past the page`() {
        val zoom = ZoomState(rightToLeft = false)
        val screen = Size(1000f, 2000f)
        zoom.layout(Size(1000f, 1500f), screen)
        assertEquals(Offset(0f, 250f), zoom.offset)
        assertFalse(zoom.canPan(Offset(-50f, 0f)))

        zoom.zoomBy(2f, Offset(500f, 1000f))
        assertEquals(2f, zoom.scale)
        assertEquals(Offset(-500f, -500f), zoom.offset)
        assertTrue(zoom.canPan(Offset(-50f, 0f)))
        // At the right edge a further drag isn't the page's: the pager turns it.
        zoom.panBy(Offset(-5000f, 0f))
        assertEquals(-1000f, zoom.offset.x)
        assertFalse(zoom.canPan(Offset(-50f, 0f)))
        assertTrue(zoom.canPan(Offset(50f, 0f)))

        zoom.toggle(Offset(100f, 100f))
        assertEquals(1f, zoom.scale)
        assertEquals(Offset(0f, 250f), zoom.offset)
        zoom.zoomBy(100f, Offset.Zero)
        assertEquals(ZoomState.MAX_ZOOM, zoom.scale)
    }

    @Test
    fun `a page wider than the screen starts on the side reading starts from`() {
        val screen = Size(1000f, 1000f)
        val rtl = ZoomState(rightToLeft = true).apply { layout(Size(1800f, 3000f), screen) }
        assertEquals(Offset(-800f, 0f), rtl.offset)
        val ltr = ZoomState(rightToLeft = false).apply { layout(Size(1800f, 3000f), screen) }
        assertEquals(Offset(0f, 0f), ltr.offset)
    }

    private fun page(index: Int, text: String? = null) =
        Page(index.toUInt(), if (text == null) "https://example.org/$index.png" else null, text, emptyMap(), null, null)

    @Test
    fun `the strip holds a place for pages that aren't loaded and cuts tall ones`() {
        val state = ReaderState(pages = listOf(page(0), page(1), page(2, "The end")))
        val tall = IntSize(500, 5000)
        val items = stripItems(state, { if (it == 1) tall.whole else null }, listOf(tall), width = 1000, gap = 10)
        assertEquals(listOf("0-0", "1-0", "1-1", "1-2", "2-0", "end"), items.map { it.key })
        // The estimate follows the pages known so far.
        assertEquals(10_000, items[0].height)
        assertEquals(10_000, items.filterIsInstance<StripItem.Piece>().sumOf { it.height })
        // Pieces of one page touch; the gap comes after the last.
        assertEquals(listOf(0, 0, 10), items.filterIsInstance<StripItem.Piece>().map { it.gap })
        assertEquals(2, items.last().page)
    }

    @Test
    fun `scrolling back into a page that turns out taller doesn't move what is below it`() {
        val state = ReaderState(pages = listOf(page(0), page(1)))
        val known = IntSize(1000, 1500)
        val before = stripItems(state, { if (it == 1) known.whole else null }, listOf(known), 1000, 0)
        val tall = IntSize(1000, 5000)
        val after = stripItems(state, { if (it == 1) known.whole else tall.whole }, listOf(known, tall), 1000, 0)
        // 300 px of page 0 are visible at the top; they stay 300 once it is 5000 px tall.
        val (index, offset) = keepBelow(before, after, first = 0, offset = 1200, viewport = 2000)!!
        val shown = after.take(3).sumOf { it.height!! } - (after.take(index).sumOf { it.height!! } + offset)
        assertEquals(300, shown)
        // Nothing to keep while the page fills the screen, or when it starts on screen.
        assertNull(keepBelow(before, after, first = 0, offset = 100, viewport = 1000))
        assertNull(keepBelow(before, after, first = 0, offset = 0, viewport = 2000))
    }
}
