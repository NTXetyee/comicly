package app.comicly

import android.graphics.Bitmap
import app.comicly.core.UpscaleModel
import app.comicly.upscale.AnimeVideo
import app.comicly.upscale.Engines
import app.comicly.upscale.ScreenMotion
import app.comicly.upscale.UpscaleDevice
import app.comicly.upscale.Upscaler
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Upscaling on the graphics chip waits while a page moves, and goes on when it is still. */
class ScreenMotionTest : CoreTest() {
    private val tiles = AtomicInteger()
    private fun engines(holds: Boolean) = object : Engines {
        override fun animeVideo(device: UpscaleDevice) = AnimeVideo(holds) { RepeatModel(it, 1f) { tiles.incrementAndGet() } }
        override fun anime4k() = error("Not asked for")
    }

    private val page = ByteArrayOutputStream().also {
        Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    @Before @After fun still() = ScreenMotion.reset()

    private fun upscaler(holds: Boolean) = fakeUpscaler(engines(holds)).also { runBlocking { it.ensureProbed() } }

    @Test
    fun `no tile starts while the page moves, and all of them after it`() = runBlocking {
        val upscaler = upscaler(holds = true)
        val moving = async(Dispatchers.Default) { repeat(20) { ScreenMotion.moved(); delay(20) } }
        delay(30)
        val work = async(Dispatchers.Default) { upscaler.upscale(page, UpscaleModel.ANIME_VIDEO_V3, 2, 0) }
        moving.await()
        assertEquals(0, tiles.get())
        assertTrue(withTimeout(10_000) { work.await() } is Upscaler.Outcome.Done)
        assertEquals(4, tiles.get())
    }

    @Test
    fun `a page nobody wants any more doesn't wait for the end of the movement`() = runBlocking {
        val upscaler = upscaler(holds = true)
        val moving = async(Dispatchers.Default) { while (true) { ScreenMotion.moved(); delay(20) } }
        delay(30)
        val work = async(Dispatchers.Default) { upscaler.upscale(page, UpscaleModel.ANIME_VIDEO_V3, 2, 0) }
        delay(100)
        withTimeout(2_000) { work.cancelAndJoin() }
        assertEquals(0, tiles.get())
        moving.cancelAndJoin()
    }

    @Test
    fun `an engine that gives way by itself, or runs on the processor, goes on`() = runBlocking {
        val upscaler = upscaler(holds = false)
        repeat(3) { ScreenMotion.touched() }
        assertTrue(ScreenMotion.moving)
        upscaler.upscale(page, UpscaleModel.ANIME_VIDEO_V3, 2, 0)
        assertEquals(4, tiles.get())
        delay(500)
        assertFalse(ScreenMotion.moving)
    }
}
