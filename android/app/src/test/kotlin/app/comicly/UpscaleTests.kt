package app.comicly

import app.comicly.core.BakeOutcome
import app.comicly.core.UpscaleModel.ANIME4_K
import app.comicly.core.UpscaleModel.ANIME_VIDEO_V3
import app.comicly.upscale.AnimeVideo
import app.comicly.upscale.BakeUpscaler
import app.comicly.upscale.FourToThree
import app.comicly.upscale.PictureCheck
import app.comicly.upscale.PixelSource
import app.comicly.upscale.PngWriter
import app.comicly.upscale.ProbeKind
import app.comicly.upscale.ProbeProblem
import app.comicly.upscale.ProbeResult
import app.comicly.upscale.Prober
import app.comicly.upscale.RowSink
import app.comicly.upscale.Slow
import app.comicly.upscale.TestPage
import app.comicly.upscale.UpscaleChoice
import app.comicly.upscale.UpscaleDevice
import app.comicly.upscale.UpscaleProbe
import app.comicly.upscale.UpscaleStatus
import app.comicly.upscale.Upscaler
import app.comicly.upscale.argb
import app.comicly.upscale.probeDevice
import java.io.ByteArrayInputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** Keeps the rows it gets. */
private class Collected(val width: Int, height: Int) : RowSink {
    val pixels = IntArray(width * height)
    var rows = 0
    override fun add(argb: IntArray, rows: Int) {
        argb.copyInto(pixels, this.rows * width, 0, rows * width)
        this.rows += rows
    }
}

private fun repeated(page: PixelSource, scale: Int): IntArray {
    val source = IntArray(page.width * page.height).also { page.read(it, 0, 0, page.width, page.height) }
    return IntArray(source.size * scale * scale) {
        val x = it % (page.width * scale) / scale
        val y = it / (page.width * scale) / scale
        source[y * page.width + x]
    }
}

class UpscaleChoiceTest {
    @Test
    fun `the GPU within the limit wins even when the CPU is faster`() {
        assertEquals(UpscaleDevice.GPU, UpscaleChoice.choose(600.0, 100.0))
        assertFalse(UpscaleChoice.needsCpuProbe(600.0))
    }

    @Test
    fun `over the limit the faster one runs`() {
        assertTrue(UpscaleChoice.needsCpuProbe(601.0))
        assertEquals(UpscaleDevice.GPU, UpscaleChoice.choose(3000.0, 9000.0))
        assertEquals(UpscaleDevice.CPU, UpscaleChoice.choose(9000.0, 3000.0))
        assertEquals(UpscaleDevice.GPU, UpscaleChoice.choose(3000.0, 3000.0))
    }

    @Test
    fun `without a GPU the CPU runs, and without either nothing`() {
        assertTrue(UpscaleChoice.needsCpuProbe(null))
        assertEquals(UpscaleDevice.CPU, UpscaleChoice.choose(null, 40_000.0))
        assertEquals(UpscaleDevice.GPU, UpscaleChoice.choose(3000.0, null))
        assertNull(UpscaleChoice.choose(null, null))
    }

    @Test
    fun `the reference page is 48 tiles of 224 and 12 of 512`() {
        assertEquals(48, UpscaleChoice.referenceTiles(AnimeVideo.STEP, AnimeVideo.OVERLAP))
        assertEquals(12, UpscaleChoice.referenceTiles(512, 0))
    }
}

class UpscaleStatusTest {
    private fun ms(value: Double) = ProbeResult(ms = value)
    private val broken = ProbeResult(problem = ProbeProblem.CANT_RUN)

    @Test
    fun `nothing runs before the test and after too many failures`() {
        assertFalse(UpscaleStatus().available)
        val works = UpscaleStatus(UpscaleProbe(gpu = ms(5.0), anime4k = ms(10.0)))
        assertTrue(works.available)
        assertFalse(works.copy(stopped = true).available)
        assertNull(works.copy(stopped = true).resolve(ANIME_VIDEO_V3))
    }

    @Test
    fun `a model that can't run gives way to the other`() {
        val shaders = UpscaleStatus(UpscaleProbe(gpu = broken, cpu = broken, anime4k = ms(10.0)))
        assertEquals(ANIME4_K, shaders.resolve(ANIME_VIDEO_V3))
        assertNull("Anime4K isn't slow", shaders.slow(ANIME_VIDEO_V3))
        val video = UpscaleStatus(UpscaleProbe(gpu = broken, cpu = ms(500.0), anime4k = broken))
        assertEquals(ANIME_VIDEO_V3, video.resolve(ANIME4_K))
        assertEquals("choosing Anime4K runs the slow one", Slow(24_000.0, noGpu = true), video.slow(ANIME4_K))
    }

    @Test
    fun `Anime4K over the limit can't be picked, except in test builds`() {
        val slow = UpscaleStatus(UpscaleProbe(anime4k = ms(51.0)))
        assertTrue(slow.anime4kTooSlow)
        assertFalse(slow.isAvailable(ANIME4_K))
        assertTrue(UpscaleStatus(UpscaleProbe(anime4k = ms(50.0))).isAvailable(ANIME4_K))
        assertTrue(slow.copy(testing = true).isAvailable(ANIME4_K))
    }

    @Test
    fun `the warning counts the whole page and says why`() {
        // 48 tiles of 10 ms and 120 ms of other work are exactly the limit.
        assertNull(UpscaleStatus(UpscaleProbe(gpu = ms(10.0), overheadMs = 120.0)).slow(ANIME_VIDEO_V3))
        assertEquals(Slow(601.0, noGpu = false), UpscaleStatus(UpscaleProbe(gpu = ms(10.0), overheadMs = 121.0)).slow(ANIME_VIDEO_V3))
        // The CPU is faster than a GPU that works: "no GPU" would be wrong.
        val both = UpscaleStatus(UpscaleProbe(gpu = ms(900.0), cpu = ms(400.0)))
        assertEquals(UpscaleDevice.CPU, both.device)
        assertEquals(false, both.slow(ANIME_VIDEO_V3)?.noGpu)
    }
}

class ProbeDeviceTest {
    private class Scripted(private val results: Map<ProbeKind, ProbeResult>) : Prober {
        val asked = mutableListOf<ProbeKind>()
        var closed = 0
        override suspend fun probe(kind: ProbeKind): ProbeResult {
            asked += kind
            return results[kind] ?: ProbeResult(problem = ProbeProblem.CRASHED)
        }
        override fun done() {
            closed++
        }
    }

    @Test
    fun `a fast GPU needs no CPU test`() = runBlocking {
        val prober = Scripted(mapOf(ProbeKind.ANIME4K to ProbeResult(4.0, name = "GPU 1"), ProbeKind.GPU to ProbeResult(8.0), ProbeKind.OVERHEAD to ProbeResult(90.0)))
        val probe = prober.probeDevice()
        assertEquals(listOf(ProbeKind.ANIME4K, ProbeKind.OVERHEAD, ProbeKind.GPU), prober.asked)
        assertEquals(UpscaleProbe(ProbeResult(8.0), null, ProbeResult(4.0, name = "GPU 1"), 90.0), probe)
        assertEquals(1, prober.closed)
    }

    @Test
    fun `a slow or crashing GPU brings in the CPU`() = runBlocking {
        val slow = Scripted(mapOf(ProbeKind.GPU to ProbeResult(60.0), ProbeKind.CPU to ProbeResult(700.0)))
        assertEquals(UpscaleDevice.GPU, UpscaleStatus(slow.probeDevice()).device)
        val crashing = Scripted(mapOf(ProbeKind.CPU to ProbeResult(700.0)))
        val probe = crashing.probeDevice()
        assertEquals(ProbeProblem.CRASHED, probe.gpu?.problem)
        assertEquals(UpscaleDevice.CPU, UpscaleStatus(probe).device)
    }

    @Test
    fun `animevideov3 isn't tried on a software renderer`() = runBlocking {
        val name = "Android Emulator OpenGL ES Translator (Google SwiftShader)"
        val prober = Scripted(mapOf(ProbeKind.ANIME4K to ProbeResult(400.0, name = name), ProbeKind.CPU to ProbeResult(900.0)))
        val probe = prober.probeDevice()
        assertFalse(ProbeKind.GPU in prober.asked)
        assertEquals(ProbeProblem.NO_GPU, probe.gpu?.problem)
        assertEquals(true, UpscaleStatus(probe).slow(ANIME_VIDEO_V3)?.noGpu)
    }
}

class PngWriterTest {
    /** Reads with Java's own decoder, so the writer isn't checked against itself. */
    private fun decoded(png: ByteArray): Triple<Int, Int, IntArray> {
        val image = ImageIO.read(ByteArrayInputStream(png))
        val pixels = IntArray(image.width * image.height)
        for (y in 0 until image.height) for (x in 0 until image.width) pixels[y * image.width + x] = image.getRGB(x, y)
        return Triple(image.width, image.height, pixels)
    }

    private fun write(page: TestPage, vararg bands: Int): ByteArray {
        val png = PngWriter(page.width, page.height)
        var top = 0
        for (rows in bands) {
            // Larger than needed, like an engine's band at the bottom of a page.
            val band = IntArray(page.width * (rows + 5))
            page.read(band, 0, top, page.width, rows)
            png.add(band, rows)
            top += rows
        }
        return png.finish()
    }

    @Test
    fun `another decoder reads back every pixel, however the rows arrive`() {
        val page = TestPage(301, 200)
        val expected = IntArray(301 * 200).also { page.read(it, 0, 0, 301, 200) }
        for (bands in listOf(intArrayOf(200), intArrayOf(64, 64, 64, 8), intArrayOf(1, 130, 69))) {
            val (w, h, pixels) = decoded(write(page, *bands))
            assertEquals(301 to 200, w to h)
            assertArrayEquals(expected, pixels)
        }
    }

    @Test
    fun `long pages keep a right checksum`() {
        // Many strips: the checksum's halves wrap around many times.
        val page = TestPage(64, 9000)
        val (_, _, pixels) = decoded(write(page, 5000, 4000))
        assertArrayEquals(IntArray(64 * 9000).also { page.read(it, 0, 0, 64, 9000) }, pixels)
    }

    @Test(expected = IllegalStateException::class)
    fun `an unfinished page is no PNG`() {
        PngWriter(4, 4).apply { add(IntArray(8), 2) }.finish()
    }
}

class TilesTest {
    private fun run(page: PixelSource, scale: Int, tiles: () -> Unit = {}): IntArray {
        val sink = Collected(page.width * scale, page.height * scale)
        AnimeVideo { RepeatModel(it, ran = tiles) }.run(page, scale, sink) {}
        assertEquals(page.height * scale, sink.rows)
        return sink.pixels
    }

    @Test
    fun `tiles join without a seam at any size and scale`() {
        for ((w, h) in listOf(90 to 70, 256 to 256, 257 to 300, 700 to 230)) {
            val page = TestPage(w, h)
            for (scale in 2..4) assertArrayEquals("$w×$h at $scale", repeated(page, scale), run(page, scale))
        }
    }

    @Test
    fun `a page that fits in a tile runs once`() {
        var tiles = 0
        run(TestPage(256, 256), 2) { tiles++ }
        assertEquals(1, tiles)
        run(TestPage(1200, 1700), 2) { tiles++ }
        assertEquals(49, tiles)
    }

    @Test
    fun `four to three keeps flat colour and averages by area`() {
        val flat = argb(12, 200, 255)
        assertTrue(FourToThree.shrink(IntArray(16 * 8) { flat }, 16, 8).all { it == flat })
        // A white first column: the first small pixel is three quarters white.
        val shrunk = FourToThree.shrink(IntArray(16) { if (it % 4 == 0) argb(255, 255, 255) else argb(0, 0, 0) }, 4, 4)
        assertEquals(listOf(191, 0, 0), shrunk.take(3).map { it and 255 })
    }

    @Test
    fun `a wrong picture is noticed`() {
        val page = TestPage(256)
        fun check(change: (Int) -> Int): Boolean {
            val right = repeated(page, 2)
            val shown = IntArray(right.size) { change(right[it]) }
            return PictureCheck(page).apply { add(shown, 512) }.looksRight()
        }
        assertTrue(check { it })
        assertFalse("black", check { argb(0, 0, 0) })
        assertFalse("red and blue swapped", check { argb(it and 255, (it shr 8) and 255, (it shr 16) and 255) })
        val shifted = repeated(page, 2).let { all -> IntArray(all.size) { all[(it + 16) % all.size] } }
        assertFalse("shifted", PictureCheck(page).apply { add(shifted, 512) }.looksRight())
        assertFalse("half a page", PictureCheck(page).apply { add(repeated(page, 2), 256) }.looksRight())
    }
}

/** The upscaler with engines that only repeat pixels; Robolectric decodes the images. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpscalerTest {
    private fun png(width: Int, height: Int): ByteArray {
        val page = TestPage(width, height)
        val all = IntArray(width * height).also { page.read(it, 0, 0, width, height) }
        return PngWriter(width, height).apply { add(all, height) }.finish()
    }

    @Test
    fun `a page comes back enlarged, with the engine kept for the next one`() = runBlocking {
        val engines = FakeEngines()
        val upscaler = fakeUpscaler(engines)
        assertEquals(Upscaler.Outcome.Unavailable, upscaler.upscale(png(40, 60), ANIME_VIDEO_V3, 2, 0))
        upscaler.ensureProbed()
        val done = upscaler.upscale(png(300, 60), ANIME_VIDEO_V3, 3, 0) as Upscaler.Outcome.Done
        val image = ImageIO.read(ByteArrayInputStream(done.png))
        assertEquals(900 to 180, image.width to image.height)
        val expected = repeated(TestPage(300, 60), 3)
        assertEquals(expected[100 * 900 + 777], image.getRGB(777, 100))
        upscaler.upscale(png(40, 60), ANIME_VIDEO_V3, 3, 0)
        assertEquals(listOf("video on GPU"), engines.opened)
        upscaler.upscale(png(40, 60), ANIME4_K, 2, 0)
        assertEquals(listOf("video on GPU", "anime4k"), engines.opened)
        assertEquals(1, engines.closed)
    }

    @Test
    fun `a test that was lost is tried again at the next starts, three times at most`() = runBlocking {
        val store = Kept(null)
        var asked = 0
        var answer = ProbeResult(problem = ProbeProblem.CRASHED)
        val prober = object : Prober {
            override suspend fun probe(kind: ProbeKind): ProbeResult {
                if (kind == ProbeKind.ANIME4K) asked++
                return answer
            }
        }
        suspend fun start() = Upscaler(prober, store, FakeEngines()).apply { ensureProbed(); ensureProbed() }
        repeat(5) { start() }
        assertEquals(3, asked)

        store.probe = null
        start()
        answer = ProbeResult(5.0, name = "GPU")
        assertEquals(5.0, start().status.value.probe!!.anime4k!!.ms!!, 0.0)
        start()
        assertEquals(5, asked)
    }

    @Test
    fun `tall and huge pages are left as they are`() = runBlocking {
        val upscaler = fakeUpscaler(FakeEngines()).apply { ensureProbed() }
        assertEquals(Upscaler.Outcome.Skipped, upscaler.upscale(png(20, 401), ANIME_VIDEO_V3, 2, 400))
        assertTrue(upscaler.upscale(png(20, 400), ANIME_VIDEO_V3, 2, 400) is Upscaler.Outcome.Done)
        assertEquals(Upscaler.Outcome.Skipped, upscaler.upscale(png(20, 4096), ANIME_VIDEO_V3, 4, 0))
        assertEquals(Upscaler.Outcome.Failed, upscaler.upscale("no image".toByteArray(), ANIME_VIDEO_V3, 2, 0))
    }

    @Test
    fun `ten failures stop upscaling, and each opens a new engine`() = runBlocking {
        val engines = FakeEngines().apply { fail = true }
        val upscaler = fakeUpscaler(engines).apply { ensureProbed() }
        repeat(9) { assertEquals(Upscaler.Outcome.Failed, upscaler.upscale(png(20, 20), ANIME_VIDEO_V3, 2, 0)) }
        assertFalse(upscaler.status.value.stopped)
        upscaler.upscale(png(20, 20), ANIME_VIDEO_V3, 2, 0)
        assertTrue(upscaler.status.value.stopped)
        assertEquals(10, engines.closed)
        assertEquals(Upscaler.Outcome.Unavailable, upscaler.upscale(png(20, 20), ANIME_VIDEO_V3, 2, 0))
    }

    @Test
    fun `cancelling stops before the next tile and doesn't count as a failure`() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var tiles = 0
        val upscaler = fakeUpscaler(FakeEngines { tiles++; started.complete(Unit); Thread.sleep(50) }).apply { ensureProbed() }
        val job = async(Dispatchers.Default) { upscaler.upscale(png(900, 900), ANIME_VIDEO_V3, 2, 0) }
        started.await()
        withTimeout(5_000) { job.cancelAndJoin() }
        assertTrue("$tiles of 25 tiles ran", tiles < 25)
        assertTrue(upscaler.upscale(png(20, 20), ANIME_VIDEO_V3, 2, 0) is Upscaler.Outcome.Done)
    }

    @Test
    fun `the engine goes when nothing is upscaled for a while`() = runBlocking {
        val engines = FakeEngines()
        val upscaler = fakeUpscaler(engines, idleMs = 50).apply { ensureProbed() }
        upscaler.upscale(png(20, 20), ANIME_VIDEO_V3, 2, 0)
        withTimeout(5_000) { while (engines.closed == 0) delay(10) }
    }

    @Test
    fun `the core gets every outcome as its own`() = runBlocking {
        val bake = BakeUpscaler(fakeUpscaler(FakeEngines()))
        assertTrue(bake.upscale(png(20, 20), ANIME_VIDEO_V3, 2u, 0u) is BakeOutcome.Done)
        assertEquals(BakeOutcome.Skipped, bake.upscale(png(20, 60), ANIME_VIDEO_V3, 2u, 50u))
        assertTrue(bake.upscale(ByteArray(3), ANIME_VIDEO_V3, 2u, 0u) is BakeOutcome.Failed)
        val nothing = UpscaleProbe(ProbeResult(problem = ProbeProblem.NO_GPU), ProbeResult(problem = ProbeProblem.CANT_RUN), null)
        assertEquals(BakeOutcome.Unavailable, BakeUpscaler(fakeUpscaler(FakeEngines(), nothing)).upscale(png(20, 20), ANIME_VIDEO_V3, 2u, 0u))
    }
}
