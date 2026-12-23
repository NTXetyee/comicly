package app.comicly

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.IntSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Chapter
import app.comicly.core.Theme
import app.comicly.core.TitleReadingMode
import app.comicly.core.TitleUpscale
import app.comicly.core.UpscaleModel
import app.comicly.data.CoreGateway
import app.comicly.ui.ReaderRequest
import app.comicly.ui.reader.LocalPageFiles
import app.comicly.ui.reader.ReaderScreen
import app.comicly.ui.reader.ReaderUpscale
import app.comicly.ui.reader.ReaderViewModel
import app.comicly.ui.upscale.LocalUpscaler
import app.comicly.upscale.UpscaleProbe
import app.comicly.upscale.UpscaleStatus
import app.comicly.upscale.Upscaler
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val on = TitleUpscale(true, UpscaleModel.ANIME_VIDEO_V3, 2u)

private fun waitFor(what: String, condition: () -> Boolean) {
    val end = System.nanoTime() + 10_000_000_000
    while (!condition()) {
        check(System.nanoTime() < end) { "Never happened: $what" }
        Thread.sleep(10)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReaderUpscaleTest {
    @get:Rule val main = MainDispatcherRule()

    private val tiles = AtomicInteger()
    private val upscaler = fakeUpscaler(FakeEngines { tiles.incrementAndGet() }).also { runBlocking { it.ensureProbed() } }
    private lateinit var core: CoreGateway
    private lateinit var key: String
    private lateinit var chapters: List<Chapter>

    private fun reader(upscaler: Upscaler = this.upscaler): ReaderViewModel = runBlocking {
        core = testCore(main.dispatcher)
        key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        chapters = core.mangaWithChapters(DEMO, key).chapters
        core.call { setTitleReadingMode(DEMO, key, TitleReadingMode.RIGHT_TO_LEFT) }
        ReaderViewModel(core, ReaderRequest(DEMO, key, chapters.last().key, null), testPages(FakePages { 100 to 150 }, main.dispatcher), upscaler = upscaler)
    }

    private fun ReaderViewModel.show(vararg pages: Int) = pages.forEach(store::want)

    @Test
    fun `off until it is turned on, then the page on screen and three more`() {
        val vm = reader()
        vm.show(0, 1, 2, 3, 4)
        assertFalse(vm.state.value.upscale.active)
        assertEquals(0, tiles.get())

        vm.setUpscale(on)
        assertTrue(vm.state.value.upscale.active)
        waitFor("pages 1 to 4 upscaled") { (0..3).all(vm.store::isUpscaled) }
        Thread.sleep(100)
        assertFalse("not further than three pages ahead", vm.store.isUpscaled(4))
        assertEquals(4, tiles.get())
        assertEquals("the page keeps its place", IntSize(100, 150), vm.store.size(0))
        assertEquals(IntSize(200, 300), vm.store.image(0)?.size)
        assertEquals("kept with the title", on, runBlocking { core.call { titleUpscale(DEMO, key) } })
    }

    @Test
    fun `off shows the originals, and on again takes the kept pages`() {
        val vm = reader()
        vm.show(0, 1)
        vm.setUpscale(on)
        waitFor("four pages") { tiles.get() == 4 && vm.store.isUpscaled(3) }
        vm.setUpscale(on.copy(on = false))
        assertEquals(IntSize(100, 150), vm.store.image(0)?.size)
        vm.setUpscale(on)
        waitFor("pages from the cache") { (0..3).all(vm.store::isUpscaled) }
        assertEquals("nothing upscaled twice", 4, tiles.get())
    }

    @Test
    fun `another scale and a reloaded page are upscaled anew`() {
        val vm = reader()
        vm.show(0)
        vm.setUpscale(on)
        waitFor("four pages") { tiles.get() == 4 && vm.store.isUpscaled(3) }
        vm.setUpscale(on.copy(scale = 3u))
        waitFor("3×") { vm.store.image(0)?.size == IntSize(300, 450) }
        waitFor("four pages at 3×") { tiles.get() == 8 && vm.store.isUpscaled(3) }
        vm.store.reload(0)
        waitFor("the page again") { tiles.get() == 9 && vm.store.isUpscaled(0) }
    }

    @Test
    fun `a page that lost its upscaled file shows its own`() {
        val vm = reader()
        vm.show(0)
        vm.setUpscale(on)
        waitFor("the first page") { vm.store.isUpscaled(0) }
        val image = vm.store.image(0)!!
        assertTrue(vm.store.dropUpscaled(0, image))
        val own = vm.store.image(0)!!
        assertEquals(IntSize(100, 150), own.size)
        assertFalse("its own file has nothing behind it", vm.store.dropUpscaled(0, own))
    }

    @Test
    fun `nothing to do for a chapter saved upscaled, or where nothing can upscale`() {
        val status = UpscaleStatus(fastDevice)
        assertTrue(ReaderUpscale(on, status = status).active)
        assertFalse(ReaderUpscale(on, status = status, chapterScale = 2).active)
        assertFalse(ReaderUpscale(on.copy(on = false), status = status).active)
        val nothing = ReaderUpscale(on, status = UpscaleStatus(UpscaleProbe()))
        assertNull(nothing.model)
        assertFalse(nothing.active)
    }
}

/** The upscaled page takes the original's place on screen (tinted here): same place, no gaps between its strips. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class ReaderUpscaleScreenshots : ScreenshotBase() {
    private fun open(mode: TitleReadingMode, size: Pair<Int, Int>, name: String) {
        val tiles = AtomicInteger()
        val upscaler = fakeUpscaler(FakeEngines(red = 0.75f) { tiles.incrementAndGet() })
        lateinit var key: String
        show(Theme.DARK, setup = { core ->
            upscaler.ensureProbed()
            key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
            core.mangaWithChapters(DEMO, key)
            core.recordOpened(DEMO, key)
            core.call { setTitleReadingMode(DEMO, key, mode) }
            core.call { setTitleUpscale(DEMO, key, on) }
        }) {
            CompositionLocalProvider(LocalPageFiles provides testPages(FakePages { size }), LocalUpscaler provides upscaler) {
                ReaderScreen(ReaderRequest(DEMO, key, null, null), onClose = {})
            }
        }
        val perPage = (size.first + 223) / 224 * ((size.second + 223) / 224)
        waitFor("two pages upscaled") {
            compose.waitForIdle()
            tiles.get() > 2 * perPage
        }
        repeat(4) {
            Thread.sleep(100)
            compose.waitForIdle()
        }
        shot(name)
    }

    @Test fun paged() = open(TitleReadingMode.RIGHT_TO_LEFT, 800 to 1200, "phone_R1_upscaled")

    @Test fun strip() = open(TitleReadingMode.WEBTOON, 400 to 3900, "phone_R2_upscaled")
}
