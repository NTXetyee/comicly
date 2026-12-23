package app.comicly

import android.app.Application
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Chapter
import app.comicly.core.TitleUpscale
import app.comicly.core.TitleReadingMode
import app.comicly.core.UpscaleModel
import app.comicly.data.CoreGateway
import app.comicly.ui.ReaderRequest
import app.comicly.ui.library.LibraryViewModel
import app.comicly.ui.onboarding.UpscalingStep
import app.comicly.ui.reader.LocalPageFiles
import app.comicly.ui.reader.ReaderScreen
import app.comicly.ui.reader.ReaderUpscale
import app.comicly.ui.upscale.ReaderUpscaleSection
import app.comicly.ui.title.ChapterRow
import app.comicly.ui.title.TitleUiState
import app.comicly.ui.title.TitleViewModel
import app.comicly.ui.upscale.LocalUpscaler
import app.comicly.ui.upscale.UpscalingSettingsPage
import app.comicly.upscale.ProbeKind
import app.comicly.upscale.ProbeProblem
import app.comicly.upscale.ProbeResult
import app.comicly.upscale.Prober
import app.comicly.upscale.UpscaleProbe
import app.comicly.upscale.Upscaler
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A GPU that works but is far over the limit, as on many phones. */
internal val slowGpu = UpscaleProbe(gpu = ProbeResult(200.0), cpu = ProbeResult(900.0), anime4k = ProbeResult(20.0, name = "Test GPU"))

/** No graphics chip that can upscale: the processor does it. */
internal val cpuOnly = UpscaleProbe(
    gpu = ProbeResult(problem = ProbeProblem.NO_GPU),
    cpu = ProbeResult(100.0),
    anime4k = ProbeResult(problem = ProbeProblem.NO_GPU),
)

internal val nothingRuns = UpscaleProbe(
    gpu = ProbeResult(problem = ProbeProblem.NO_GPU),
    cpu = ProbeResult(problem = ProbeProblem.CANT_RUN),
    anime4k = ProbeResult(problem = ProbeProblem.NO_GPU),
)

internal fun tested(probe: UpscaleProbe): Upscaler = fakeUpscaler(probe = probe).also { runBlocking { it.ensureProbed() } }

/** A device whose test is still running. */
internal fun testingUpscaler(): Upscaler = Upscaler(
    object : Prober {
        override suspend fun probe(kind: ProbeKind): ProbeResult = awaitCancellation()
    },
    Kept(null),
    FakeEngines(),
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h2000dp-mdpi", application = Application::class)
class UpscaleSettingsPageTest : ScreenshotBase() {
    private fun open(upscaler: Upscaler): CoreGateway = show {
        CompositionLocalProvider(LocalUpscaler provides upscaler) { UpscalingSettingsPage(onBack = {}) }
    }

    private fun has(text: String) = compose.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun CoreGateway.upscale() = runBlocking { call { upscaleSettings() } }

    @Test
    fun `a fast device shows everything and no warning`() {
        val core = open(tested(fastDevice))
        listOf("This device", "While reading", "Download upscaled", "Storage", "Only while charging", "Pause in battery saver").forEach {
            assertTrue(it, has(it))
        }
        assertTrue(has("GPU · animevideov3"))
        assertTrue(has("GPU · Anime4K"))
        assertTrue(has("Titles you set in the reader keep their own choice."))
        assertTrue(has("Empty"))
        assertTrue(!has("Slow on"))
        assertTrue(!has("Show original"))
        assertTrue("off by default", !core.upscale().whileReading)
        compose.onNodeWithText("Upscale while reading").performClick()
        compose.waitForIdle()
        assertTrue(core.upscale().whileReading)
    }

    @Test
    fun `a slow GPU says how slow next to the switch`() {
        val upscaler = tested(slowGpu)
        val ms = upscaler.status.value.slow(UpscaleModel.ANIME_VIDEO_V3)!!.pageMs
        val time = java.text.DecimalFormat("0.#").format(ms / 1000)
        val core = open(upscaler)
        assertTrue(has("Upscaling is slow on this phone: about $time s a page."))
        assertTrue(!has("graphics chip here"))
        assertTrue(has("Download upscaled is the better way"))
        // Anime4K is within the limit: no warning once it is the model.
        compose.onNodeWithContentDescription("Model, animevideov3", substring = true).performClick()
        compose.onNodeWithText("Anime4K").performClick()
        compose.waitForIdle()
        assertEquals(UpscaleModel.ANIME4_K, core.upscale().model)
        assertTrue(!has("Upscaling is slow on this phone"))
        assertTrue(!has("better way"))
    }

    @Test
    fun `without a graphics chip the processor does it, and Anime4K cannot be picked`() {
        val upscaler = tested(cpuOnly)
        val core = open(upscaler)
        assertTrue(has("Processor · animevideov3"))
        assertTrue(has("There’s no graphics chip here that can upscale, so the processor does it."))
        compose.onNodeWithContentDescription("Model, animevideov3", substring = true).performClick()
        compose.onNode(androidx.compose.ui.test.hasText("Anime4K") and androidx.compose.ui.test.hasClickAction()).assertIsNotEnabled()
        assertEquals(UpscaleModel.ANIME_VIDEO_V3, core.upscale().model)
    }

    @Test
    fun `a chosen model that cannot run here shows the one that does`() {
        val core = show(setup = { core -> core.call { setUpscaleSettings(upscaleSettings().copy(model = UpscaleModel.ANIME4_K)) } }) {
            CompositionLocalProvider(LocalUpscaler provides tested(cpuOnly)) { UpscalingSettingsPage(onBack = {}) }
        }
        assertTrue(has("used because Anime4K can’t run here"))
        assertEquals("the choice itself is kept", UpscaleModel.ANIME4_K, core.upscale().model)
    }

    @Test
    fun `nothing runs says why and offers no setting`() {
        open(tested(nothingRuns))
        assertTrue(has("This phone can’t upscale pages"))
        assertTrue(has("There’s no graphics chip here that can upscale."))
        listOf("Upscale while reading", "Model", "Storage", "Download upscaled", "This device").forEach { assertTrue(it, !has(it)) }
    }

    @Test
    fun `while the test runs, the rest can be set`() {
        val core = open(testingUpscaler())
        assertTrue(has("Testing what this phone can do…"))
        compose.onNodeWithContentDescription("Model", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Scale, 2×").performClick()
        compose.onNodeWithText("4×").performClick()
        compose.waitForIdle()
        assertEquals(4u, core.upscale().scale)
    }

    @Test
    fun `setup turns it on only where it works`() {
        val core = show { CompositionLocalProvider(LocalUpscaler provides tested(fastDevice)) { Column { UpscalingStep() } } }
        assertTrue(has("GPU found"))
        assertTrue(!core.upscale().whileReading)
        compose.onNodeWithText("Upscale while reading").performClick()
        compose.waitForIdle()
        assertTrue(core.upscale().whileReading)
    }

    @Test
    fun `setup offers no switch where nothing runs`() {
        show { CompositionLocalProvider(LocalUpscaler provides tested(nothingRuns)) { Column { UpscalingStep() } } }
        assertTrue(has("This phone can’t upscale pages"))
        assertTrue(!has("Upscale while reading"))
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class UpscaleReaderScreenTest : ScreenshotBase() {
    private lateinit var key: String
    private lateinit var back: OnBackPressedDispatcher

    /** Closes the open sheet, as a swipe down does. */
    private fun closeSheet() {
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.Dismiss)).performSemanticsAction(SemanticsActions.Dismiss)
        compose.waitForIdle()
    }

    private fun open(upscaler: Upscaler): CoreGateway = show(setup = { core ->
        key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        core.mangaWithChapters(DEMO, key)
        core.recordOpened(DEMO, key)
        core.call { setTitleReadingMode(DEMO, key, TitleReadingMode.RIGHT_TO_LEFT) }
    }) {
        back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
        CompositionLocalProvider(LocalPageFiles provides testPages(FakePages { 200 to 300 }), LocalUpscaler provides upscaler) {
            ReaderScreen(ReaderRequest(DEMO, key, null, null), onClose = {})
        }
    }

    private fun has(text: String) = compose.onAllNodes(androidx.compose.ui.test.hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun waitFor(what: String, condition: () -> Boolean) = compose.waitUntil(what, 10_000) {
        Thread.sleep(20)
        condition()
    }

    private fun longPressPage() {
        compose.onNodeWithTag("reader").performTouchInput { longClick(center) }
        compose.waitForIdle()
    }

    @Test
    fun `the title gets its own choice, and Compare comes with an upscaled page`() {
        val engines = FakeEngines()
        val core = open(fakeUpscaler(engines).also { runBlocking { it.ensureProbed() } })
        waitFor("the page") { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Page 1")).fetchSemanticsNodes().isNotEmpty() }
        longPressPage()
        assertTrue(has("Save"))
        assertTrue("not upscaled yet", !has("Compare"))
        closeSheet()

        compose.onNodeWithContentDescription("Reader settings").performClick()
        compose.onNodeWithText("Upscale this title").performScrollTo().performClick()
        compose.waitForIdle()
        val choice = runBlocking { core.call { titleUpscale(DEMO, key) } }
        assertTrue(choice.on)
        assertTrue("Settings stays off", !runBlocking { core.call { upscaleSettings() } }.whileReading)
        compose.onNodeWithContentDescription("Scale, 2×").performScrollTo().performClick()
        compose.onNodeWithText("3×").performClick()
        compose.waitForIdle()
        assertEquals(3u, runBlocking { core.call { titleUpscale(DEMO, key) } }.scale)
        assertEquals(2u, runBlocking { core.call { upscaleSettings() } }.scale)
        closeSheet()
        waitFor("the page upscaled") { engines.opened.isNotEmpty() }
        waitFor("Compare in the menu") {
            if (!has("Compare")) {
                if (has("Save")) closeSheet()
                compose.waitForIdle()
                longPressPage()
            }
            has("Compare")
        }
        compose.onNodeWithText("Compare").performClick()
        compose.waitForIdle()
        assertTrue(has("Original"))
        assertTrue(has("animevideov3 · 3×"))

        val divider = compose.onNodeWithContentDescription("Divider")
        fun state() = divider.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.StateDescription]
        assertEquals("50% original", state())
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.8f) }
        assertEquals("80% original", state())
        compose.onNodeWithTag("compare").performTouchInput { swipeRight(startX = width * 0.2f, endX = width * 0.95f) }
        compose.waitForIdle()
        assertTrue(state(), state().removeSuffix("% original").toInt() > 85)

        // Zoomed, a drag moves the page and leaves the divider.
        divider.performSemanticsAction(SemanticsActions.SetProgress) { it(0.5f) }
        compose.onNodeWithTag("compare").performTouchInput { doubleClick(percentOffset(0.2f, 0.5f)) }
        compose.waitForIdle()
        compose.onNodeWithTag("compare").performTouchInput { swipeRight(startX = width * 0.1f, endX = width * 0.4f) }
        compose.waitForIdle()
        assertEquals("50% original", state())

        compose.runOnUiThread { back.onBackPressed() }
        compose.waitForIdle()
        compose.onNode(hasTestTag("compare")).assertDoesNotExist()
        compose.onNodeWithTag("reader").assertExists()
    }

    @Test
    fun `a chapter saved upscaled says so`() {
        val status = tested(fastDevice).status.value
        val choice = TitleUpscale(true, UpscaleModel.ANIME_VIDEO_V3, 2u)
        show { Column { ReaderUpscaleSection(ReaderUpscale(choice, status = status, chapterScale = 2), onChange = {}) } }
        assertTrue(has("Pages of this chapter are already upscaled 2×"))
    }

    @Test
    fun `no upscaling section where nothing can upscale`() {
        open(tested(nothingRuns))
        waitFor("the page") { compose.onAllNodes(androidx.compose.ui.test.hasContentDescription("Page 1")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Reader settings").performClick()
        compose.waitForIdle()
        assertTrue(has("Display"))
        assertTrue(!has("Upscale this title"))
    }
}

/** "Download upscaled" against the core's real queue. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class UpscaleDownloadTest {
    @get:Rule val main = MainDispatcherRule()

    private lateinit var core: CoreGateway
    private lateinit var key: String
    private lateinit var chapters: List<Chapter>

    private fun title(): TitleViewModel = runBlocking {
        core = testCore(main.dispatcher)
        key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        chapters = core.mangaWithChapters(DEMO, key).chapters
        TitleViewModel(core, DEMO, key)
    }

    private fun queue() = runBlocking { core.call { downloads() } }

    @Test
    fun `the selection is queued upscaled at the scale in Settings, oldest first`() {
        val vm = title()
        runBlocking { core.call { setUpscaleSettings(upscaleSettings().copy(scale = 3u)) } }
        vm.toggle(chapters[0].key)
        vm.toggle(chapters[1].key)
        vm.downloadUpscaledSelected()
        assertEquals(listOf(chapters[1].key, chapters[0].key), queue().map { it.chapter.key })
        assertEquals(listOf(3u, 3u), queue().map { it.upscale })
        assertEquals("nothing left to add", 0, vm.state.value.rows.filter { it.key in setOf(chapters[0].key, chapters[1].key) }.count(vm.state.value::canUpscale))
    }

    @Test
    fun `unread upscaled leaves out what is read`() {
        val vm = title()
        runBlocking { core.call { markRead(DEMO, key, listOf(chapters.last().key), true) } }
        vm.downloadUnreadUpscaled()
        assertEquals(chapters.dropLast(1).reversed().map { it.key }, queue().map { it.chapter.key })
        assertEquals(0, vm.state.value.unreadToUpscale)
    }

    @Test
    fun `without the source only downloaded chapters can be upscaled`() {
        title()
        val rows = listOf(ChapterRow(chapters[0], downloaded = true), ChapterRow(chapters[1]))
        val state = TitleUiState(sourceMissing = true, rows = rows)
        assertEquals(listOf(true, false), rows.map(state::canUpscale))
        assertEquals(1, state.unreadToUpscale)
    }

    @Test
    fun `the library selection queues unread chapters upscaled, once`() {
        title()
        val id = runBlocking { core.addToLibrary(DEMO, key, emptyList()) }
        val library = LibraryViewModel(core)
        library.toggle(id)
        assertTrue(library.state.value.actions.downloadUpscaled)
        library.downloadUnreadUpscaled()
        assertEquals(chapters.reversed().map { it.key }, queue().map { it.chapter.key })
        assertTrue(queue().all { it.upscale == 2u })

        library.toggle(id)
        assertTrue("all queued upscaled", !library.state.value.actions.downloadUpscaled)
        assertTrue("and nothing to download", !library.state.value.actions.download)
    }
}
