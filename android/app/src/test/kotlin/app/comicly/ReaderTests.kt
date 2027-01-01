package app.comicly

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Chapter
import app.comicly.core.ChapterProgress
import app.comicly.core.PageLayout
import app.comicly.core.ReaderBackground
import app.comicly.core.Theme
import app.comicly.core.TitleReadingMode
import app.comicly.data.CoreGateway
import app.comicly.data.PageFiles
import app.comicly.ui.ReaderRequest
import app.comicly.ui.reader.LocalPageFiles
import app.comicly.ui.reader.ReaderScreen
import app.comicly.ui.reader.ReaderSettingsPage
import app.comicly.ui.reader.ReaderViewModel
import app.comicly.ui.reader.Spread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class ReaderViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private lateinit var core: CoreGateway
    private lateinit var key: String
    private lateinit var chapters: List<Chapter>

    private suspend fun openTitle(mode: TitleReadingMode = TitleReadingMode.RIGHT_TO_LEFT) {
        core = testCore(main.dispatcher)
        key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        chapters = core.mangaWithChapters(DEMO, key).chapters
        core.call { setTitleReadingMode(DEMO, key, mode) }
    }

    /** As navigation makes it: with the reader's own arguments in it. */
    private fun handle(chapter: Chapter? = null, page: Int? = null) =
        SavedStateHandle(mapOf("sourceId" to DEMO, "mangaKey" to key, "chapter" to chapter?.key, "page" to (page ?: -1)))

    private fun reader(chapter: Chapter? = null, page: Int? = null, saved: SavedStateHandle = handle(chapter, page), now: () -> Long = { 0L }) =
        ReaderViewModel(core, ReaderRequest(DEMO, key, chapter?.key, page), testPages(io = main.dispatcher), saved, now = now)

    private suspend fun progress(chapter: Chapter): ChapterProgress? = core.call { chapterProgress(DEMO, key) }.firstOrNull { it.chapterKey == chapter.key }

    @Test
    fun `opens a chapter and moves between chapters in reading order`() = runTest {
        openTitle()
        // The source lists newest first: the last one is the first to read.
        val vm = reader(chapters.last())
        val state = vm.state.value
        assertNull(state.error)
        assertTrue(state.pages.isNotEmpty())
        assertNotNull(state.next)
        assertNull(state.previous)
        assertEquals(0, vm.page.value)

        vm.nextChapter()
        assertEquals(chapters[chapters.lastIndex - 1].key, vm.state.value.chapter?.key)
        vm.previousChapter()
        assertEquals(chapters.last().key, vm.state.value.chapter?.key)
        assertEquals(0, vm.page.value)

        // Turning back past a chapter's first page lands on the last page before it.
        vm.nextChapter()
        vm.previousChapterEnd()
        assertEquals(vm.state.value.pages.lastIndex, vm.page.value)
    }

    @Test
    fun `trying again after a chapter failed to open keeps the page that was asked for`() = runTest {
        openTitle()
        val vm = reader(chapters[chapters.lastIndex - 1])
        vm.report(2)
        core.uninstallSource(DEMO)
        // Turning back past the first page asks for the chapter before, at its end.
        vm.previousChapterEnd()
        assertNotNull(vm.state.value.error)
        core.installSource(DEMO)
        vm.retry()
        assertNull(vm.state.value.error)
        assertEquals(chapters.last().key, vm.state.value.chapter?.key)
        assertEquals(vm.state.value.pages.lastIndex, vm.page.value)
    }

    @Test
    fun `writes progress at most once a second, and the last page at once`() = runTest {
        openTitle()
        val chapter = chapters.last()
        var now = 0L
        val vm = reader(chapter, now = { now })
        // Opening wrote page 0; a quick scroll is held back until the interval passes.
        vm.report(1)
        vm.report(2)
        assertEquals(0u, progress(chapter)!!.page)
        vm.flush()
        assertEquals(2u, progress(chapter)!!.page)

        now += ReaderViewModel.PROGRESS_INTERVAL_MS
        vm.report(3)
        assertEquals(3u, progress(chapter)!!.page)
        assertFalse(progress(chapter)!!.read)

        vm.report(vm.state.value.pages.lastIndex)
        assertTrue(progress(chapter)!!.read)
    }

    @Test
    fun `resumes on the saved page, and at the start of a finished chapter`() = runTest {
        openTitle()
        val chapter = chapters.last()
        reader(chapter).apply {
            report(2)
            flush()
        }
        assertEquals(2, reader(chapter).page.value)
        // Without a chapter: the core's resume point.
        reader().run {
            assertEquals(chapter.key, state.value.chapter?.key)
            assertEquals(2, page.value)
        }
        core.call { markRead(DEMO, key, listOf(chapter.key), true) }
        assertEquals(0, reader(chapter).page.value)
        assertEquals(chapters[chapters.lastIndex - 1].key, reader().state.value.chapter?.key)
    }

    @Test
    fun `a title that was never opened loads its chapters first`() = runTest {
        core = testCore(main.dispatcher)
        key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        val vm = reader()
        assertNull(vm.state.value.error)
        assertTrue(vm.state.value.pages.isNotEmpty())
        assertTrue(vm.state.value.mangaTitle.isNotEmpty())
    }

    @Test
    fun `comes back to the chapter and page on screen after the system stopped the app`() = runTest {
        openTitle()
        val saved = handle(chapters.last())
        reader(chapters.last(), saved = saved).apply {
            nextChapter()
            report(3)
        }
        val vm = reader(chapters.last(), saved = saved)
        assertEquals(chapters[chapters.lastIndex - 1].key, vm.state.value.chapter?.key)
        assertEquals(3, vm.page.value)
    }

    @Test
    fun `two pages side by side when there is room, text pages alone`() = runTest {
        openTitle()
        val vm = reader(chapters.last())
        val count = vm.state.value.pages.size
        assertEquals(count, vm.state.value.spreads.size)
        vm.setRoomForTwo(true)
        assertEquals(Spread(0), vm.state.value.spreads.first())
        assertEquals(Spread(1, 2), vm.state.value.spreads[1])
        assertEquals(1, vm.state.value.spreadOf(2))
        // The demo chapter ends with a text page.
        assertNull(vm.state.value.pages.last().url)
        assertEquals(Spread(count - 1), vm.state.value.spreads.last())
        vm.changeSettings { it.copy(readerPageLayout = PageLayout.SINGLE) }
        assertEquals(count, vm.state.value.spreads.size)
    }

    @Test
    fun `mode and settings changes keep the page`() = runTest {
        openTitle()
        val vm = reader(chapters.last(), page = 2)
        vm.setTitleMode(TitleReadingMode.WEBTOON)
        assertEquals(app.comicly.core.ReadingMode.WEBTOON, vm.state.value.mode)
        assertEquals(TitleReadingMode.WEBTOON, core.call { titleReadingMode(DEMO, key) })
        assertEquals("only a webtoon keeps its margins", core.call { cropFits(DEMO, key) }, vm.state.value.canCrop)
        vm.changeSettings { it.copy(readerBackground = ReaderBackground.WHITE) }
        assertEquals(ReaderBackground.WHITE, vm.state.value.settings?.readerBackground)
        assertEquals(ReaderBackground.WHITE, core.settings().readerBackground)
        assertEquals(2, vm.page.value)
    }

    @Test
    fun `leaving at the end of the last chapter asks once, for a library title that isn't completed`() = runTest {
        openTitle()
        suspend fun atEnd(): ReaderViewModel = reader(chapters.first()).apply { report(state.value.pages.lastIndex) }
        val running = core.call { mangaDetails(DEMO, key) }.status.let { it == app.comicly.core.MangaStatus.ONGOING || it == app.comicly.core.MangaStatus.HIATUS }

        // Not in the library: closes.
        atEnd().run { close(); assertTrue(state.value.closed) }

        val title = core.addToLibrary(DEMO, key, emptyList())
        atEnd().run {
            close()
            if (running) {
                assertTrue(state.value.closed)
                return@runTest
            }
            assertEquals(title, state.value.askCompleted)
            assertFalse(state.value.closed)
            answerCompleted(true)
            assertTrue(state.value.closed)
        }
        val completed = core.folders().first { it.statusKey == "completed" }.id
        assertTrue(completed in core.titleFolders(title))
        atEnd().run { close(); assertTrue(state.value.closed) }
    }

    @Test
    fun `leaving in the middle just closes`() = runTest {
        openTitle()
        core.addToLibrary(DEMO, key, emptyList())
        reader(chapters.first()).run { close(); assertTrue(state.value.closed) }
    }

    @Test
    fun `the chapter list carries read state`() = runTest {
        openTitle()
        core.call { markRead(DEMO, key, listOf(chapters.last().key), true) }
        val rows = reader(chapters.first()).chapterRows()
        assertEquals(chapters.map { it.key }, rows.map { it.chapter.key })
        assertTrue(rows.last().progress!!.read)
        assertFalse(rows.last().downloaded)
    }
}

/** The reader as a user drives it: taps, swipes, sheets. Also draws its screens. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class ReaderScreenTest : ScreenshotBase() {
    private var closed = 0
    private var returned = 0
    private lateinit var key: String
    private lateinit var chapters: List<Chapter>

    private fun open(
        mode: TitleReadingMode,
        pages: PageFiles = testPages(),
        theme: Theme = Theme.DARK,
        chapter: (List<Chapter>) -> Chapter = { it.last() },
        page: Int? = null,
        setup: suspend (CoreGateway) -> Unit = {},
    ): CoreGateway {
        val core = show(theme, setup = { core ->
            key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
            chapters = core.mangaWithChapters(DEMO, key).chapters
            core.recordOpened(DEMO, key)
            core.call { setTitleReadingMode(DEMO, key, mode) }
            setup(core)
        }) {
            CompositionLocalProvider(LocalPageFiles provides pages) {
                ReaderScreen(ReaderRequest(DEMO, key, chapter(chapters).key, page), onClose = { closed++ }, onReturnToTitle = { returned++ })
            }
        }
        settle()
        return core
    }

    /** Pages load and decode on other threads: until none is waited for, and a moment more to draw them. */
    private fun settle() {
        compose.waitForIdle()
        compose.waitUntil(10_000) { compose.onAllNodesWithTag("page_waiting").fetchSemanticsNodes().isEmpty() }
        repeat(4) {
            compose.waitForIdle()
            Thread.sleep(60)
        }
        compose.waitForIdle()
    }

    private val reader get() = compose.onNodeWithTag("reader")
    private fun tapAt(x: Float) {
        reader.performTouchInput { click(Offset(width * x, height / 2f)) }
        // A tap in the middle waits for a second one.
        compose.mainClock.advanceTimeBy(500)
        settle()
    }

    private fun onPage(core: CoreGateway): Int = runBlocking {
        core.call { chapterProgress(DEMO, key) }.maxByOrNull { it.updatedAt }?.page?.toInt() ?: -1
    }

    private fun pageShown(number: Int) = compose.onNodeWithContentDescription("Page $number").assertIsDisplayed()

    @Test fun `right to left turns with taps and swipes`() {
        open(TitleReadingMode.RIGHT_TO_LEFT)
        pageShown(1)
        compose.onNodeWithTag("reader_slider").assertIsDisplayed()
        shot("phone_R1_rtl_dark")

        tapAt(0.1f)
        pageShown(2)
        // Turning hides the bars.
        compose.onNodeWithTag("reader_slider").assertDoesNotExist()
        shot("phone_R1_bars_hidden")
        tapAt(0.9f)
        pageShown(1)
        reader.performTouchInput { swipeRight() }
        settle()
        pageShown(2)
        tapAt(0.5f)
        compose.onNodeWithTag("reader_slider").assertIsDisplayed()
        tapAt(0.5f)
        compose.onNodeWithTag("reader_slider").assertDoesNotExist()
    }

    @Test fun `every one of several quick taps turns a page`() {
        open(TitleReadingMode.LEFT_TO_RIGHT)
        compose.mainClock.autoAdvance = false
        repeat(3) {
            reader.performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
            // The page is still sliding when the next tap comes.
            compose.mainClock.advanceTimeBy(80)
        }
        compose.mainClock.autoAdvance = true
        settle()
        pageShown(4)
    }

    @Test fun `left to right turns the other way`() {
        open(TitleReadingMode.LEFT_TO_RIGHT, theme = Theme.LIGHT)
        shot("phone_R1_ltr_light")
        tapAt(0.9f)
        pageShown(2)
        reader.performTouchInput { swipeLeft() }
        settle()
        pageShown(3)
        reader.performTouchInput { swipeRight() }
        settle()
        pageShown(2)
    }

    @Test fun `the end page leads to the next chapter, by button or swipe, and back`() {
        open(TitleReadingMode.LEFT_TO_RIGHT, page = Int.MAX_VALUE - 1)
        tapAt(0.9f)
        compose.onNodeWithText("Finished").assertIsDisplayed()
        shot("phone_R5_dark")
        compose.onNodeWithText("Continue").performClick()
        settle()
        pageShown(1)
        // Back past the first page: the end of the chapter before.
        reader.performTouchInput { swipeRight() }
        settle()
        tapAt(0.9f)
        compose.onNodeWithText("Finished").assertIsDisplayed()
        reader.performTouchInput { swipeLeft() }
        settle()
        pageShown(1)
    }

    @Test fun `the last chapter ends with a way back`() {
        open(TitleReadingMode.LEFT_TO_RIGHT, chapter = { it.first() }, page = Int.MAX_VALUE - 1)
        tapAt(0.9f)
        compose.onNodeWithText("That’s the latest chapter.").assertIsDisplayed()
        shot("phone_R5_latest")
        compose.onNodeWithText("Return to title").performClick()
        settle()
        assertEquals(1, returned)
        assertEquals(0, closed)
    }

    @Test fun `double tap and pinch zoom, a drag moves the zoomed page, and turning resets it`() {
        open(TitleReadingMode.LEFT_TO_RIGHT)
        reader.performTouchInput { doubleClick(Offset(width / 2f, height * 0.4f)) }
        settle()
        shot("phone_R1_zoomed")
        reader.performTouchInput { swipeLeft(startX = centerX, endX = centerX - 60) }
        settle()
        pageShown(1)
        reader.performTouchInput { pinch(Offset(100f, 400f), Offset(180f, 440f), Offset(300f, 500f), Offset(210f, 460f)) }
        settle()
        pageShown(1)
        tapAt(0.9f)
        pageShown(2)
    }

    @Test fun `a tap that stops a sliding page doesn't also turn it`() {
        open(TitleReadingMode.LEFT_TO_RIGHT)
        reader.performTouchInput { doubleClick(Offset(width / 2f, height * 0.4f)) }
        settle()
        compose.mainClock.autoAdvance = false
        reader.performTouchInput { swipe(Offset(centerX, centerY), Offset(centerX, centerY - 200), durationMillis = 60) }
        compose.mainClock.advanceTimeBy(50)
        reader.performTouchInput { click(Offset(width * 0.9f, height / 2f)) }
        compose.mainClock.autoAdvance = true
        settle()
        pageShown(1)
        // The page is still now: the same tap turns it.
        tapAt(0.9f)
        pageShown(2)
    }

    @Test fun `long strip scrolls through tall pages and loads as it goes`() {
        val fake = FakePages { page -> if (page == 1) 800 to 7000 else 800 to 1200 }
        val core = open(TitleReadingMode.WEBTOON, testPages(fake))
        shot("phone_R2_bars")
        reader.performTouchInput { swipeUp() }
        settle()
        compose.onNodeWithTag("reader_slider").assertDoesNotExist()
        shot("phone_R2_scrolled")
        reader.performTouchInput { swipeUp(durationMillis = 2000) }
        settle()
        shot("phone_R2_tall")
        repeat(40) { reader.performTouchInput { swipeUp(durationMillis = 100) }; compose.waitForIdle() }
        settle()
        shot("phone_R2_end")
        val state = runBlocking { core.call { chapterProgress(DEMO, key) } }
        assertTrue(state.any { it.chapterKey == chapters.last().key && it.read })
    }

    @Test fun `long strip keeps its place when a wheel or a screen reader scrolls`() {
        val core = open(TitleReadingMode.WEBTOON)
        assertEquals(0, onPage(core))
        compose.onAllNodes(hasScrollAction()).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> scroll(0f, 6_000f).let {} }
        settle()
        assertTrue(onPage(core) > 0)
    }

    @Test
    @Config(qualifiers = "+iw-ldrtl")
    fun `a right-to-left phone language turns no page the wrong way`() {
        open(TitleReadingMode.LEFT_TO_RIGHT)
        pageShown(1)
        tapAt(0.9f)
        pageShown(2)
        tapAt(0.1f)
        pageShown(1)
        reader.performTouchInput { swipeLeft() }
        settle()
        pageShown(2)
    }

    @Test fun `a page that fails says so and can be tried again`() {
        var broken = true
        open(TitleReadingMode.LEFT_TO_RIGHT, testPages(FakePages { if (it == 0 && broken) null else 800 to 1200 }))
        compose.onNodeWithText("This page couldn’t be loaded.").assertIsDisplayed()
        shot("phone_R1_failed")
        broken = false
        compose.onNodeWithText("Try again").performClick()
        settle()
        pageShown(1)
    }

    @Test fun `settings sheet changes the mode in place`() {
        val core = open(TitleReadingMode.RIGHT_TO_LEFT, page = 2)
        compose.onNodeWithContentDescription("Reader settings").performClick()
        settle()
        shotTop("phone_R3_dark")
        compose.onNodeWithText("Right to left").assertIsSelected()
        compose.onNodeWithText("Long strip").performClick()
        settle()
        assertEquals(TitleReadingMode.WEBTOON, runBlocking { core.call { titleReadingMode(DEMO, key) } })
        compose.onNodeWithText("Long strip").assertIsSelected()
        // What doesn't apply to a strip is gone.
        compose.onNodeWithText("Scaling").assertDoesNotExist()
        shotTop("phone_R3_strip")
    }

    @Test fun `chapter list jumps to a chapter`() {
        open(TitleReadingMode.RIGHT_TO_LEFT, theme = Theme.LIGHT)
        compose.onNodeWithContentDescription("Chapters").performClick()
        settle()
        shotTop("phone_R4_light")
        compose.onNodeWithText("Reading now").assertIsDisplayed()
        compose.onNodeWithText("Vol. 1 Chapter 2").performClick()
        settle()
        compose.onNodeWithText("Vol. 1 Chapter 2").assertIsDisplayed()
        compose.onNodeWithText("Reading now").assertDoesNotExist()
        pageShown(1)
    }

    @Test fun `long strip shows the next chapter's pages too`() {
        open(TitleReadingMode.WEBTOON)
        compose.onNodeWithContentDescription("Chapters").performClick()
        settle()
        compose.onNodeWithText("Vol. 1 Chapter 2").performClick()
        settle()
        pageShown(1)
    }

    @Test fun `long press opens the page's menu`() {
        open(TitleReadingMode.RIGHT_TO_LEFT)
        reader.performTouchInput { longClick(center) }
        settle()
        compose.onNodeWithText("Save image").assertIsDisplayed()
        shotTop("phone_R7_dark")
        compose.onNodeWithText("Reload page").performClick()
        settle()
        pageShown(1)
    }

    @Test fun `finishing the title asks to mark it completed`() {
        val core = open(TitleReadingMode.LEFT_TO_RIGHT, chapter = { it.first() }, page = Int.MAX_VALUE - 1) { it.addToLibrary(DEMO, key, emptyList()) }
        val status = runBlocking { core.call { mangaDetails(DEMO, key) } }.status
        compose.onNodeWithContentDescription("Back").performClick()
        settle()
        if (status == app.comicly.core.MangaStatus.ONGOING || status == app.comicly.core.MangaStatus.HIATUS) {
            assertEquals(1, closed)
        } else {
            shotTop("phone_R5_completed")
            compose.onNodeWithText("Not now").performClick()
            settle()
            assertEquals(1, closed)
        }
    }

    @Test fun `reader settings page`() {
        show(Theme.LIGHT) { ReaderSettingsPage(onBack = {}) }
        shot("phone_T4_light")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun `tablet shows two pages in landscape`() {
        open(TitleReadingMode.RIGHT_TO_LEFT, page = 2)
        compose.onNodeWithContentDescription("Page 2, Page 3").assertIsDisplayed()
        shot("tablet_R1_dark")
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun `tablet strip is narrower than the window`() {
        open(TitleReadingMode.WEBTOON) { core -> core.setSettings(core.settings().copy(readerBackground = ReaderBackground.WHITE)) }
        shot("tablet_R2_white")
    }

    @Test
    @Config(fontScale = 1.8f)
    fun `large text`() {
        open(TitleReadingMode.LEFT_TO_RIGHT)
        shot("phone_R1_large_text")
        compose.onNodeWithContentDescription("Reader settings").performClick()
        settle()
        shotTop("phone_R3_large_text")
    }
}
