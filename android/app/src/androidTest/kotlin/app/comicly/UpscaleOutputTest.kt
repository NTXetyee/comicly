package app.comicly

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.comicly.core.UpscaleModel
import app.comicly.upscale.Anime4K
import app.comicly.upscale.AnimeVideo
import app.comicly.upscale.LiteRtModel
import app.comicly.upscale.PageEngine
import app.comicly.upscale.PageImage
import app.comicly.upscale.UpscaleDevice
import app.comicly.upscale.Upscaler
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.time.measureTimedValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The real animevideov3 on this device, against the original ONNX model, and the device's own test. */
@RunWith(AndroidJUnit4::class)
class UpscaleOutputTest : UpscaleOutput() {
    @Test
    fun animevideov3_matches_the_original_model() {
        AnimeVideo { LiteRtModel.open(app, it, UpscaleDevice.CPU) }.use { engine -> for (scale in 2..4) compare(engine, "animevideov3", scale) }
    }

    /** The test of the device in its own process, as the app runs it. */
    @Test
    fun the_device_test_finds_something_that_upscales() {
        val upscaler = Upscaler.of(app)
        runBlocking { upscaler.ensureProbed() }
        val status = upscaler.status.value
        Log.i("UpscaleOutput", "Probe: ${status.probe}")
        assertNotNull("animevideov3 runs on every device's CPU", status.device)
        assertNotNull(status.pageMs(UpscaleModel.ANIME_VIDEO_V3))
    }
}

/** Anime4K against the original shaders. Needs OpenGL ES 3.1, which not every emulator has. */
@RunWith(AndroidJUnit4::class)
class Anime4KOutputTest : UpscaleOutput() {
    @Test
    fun anime4k_matches_the_original_shaders() {
        Anime4K.open(app.assets).use { engine ->
            Log.i("UpscaleOutput", "Graphics: ${engine.deviceName}")
            for (scale in 2..4) compare(engine, "anime4k", scale)
        }
    }
}

/**
 * The real models on this device against pictures made with the original ones
 * (`android/tools/upscale_references.py`): the ONNX model and the reference shaders.
 */
abstract class UpscaleOutput {
    protected val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun picture(name: String): Bitmap = assets.open("upscale/$name.webp").use {
        requireNotNull(BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }))
    }

    internal fun compare(engine: PageEngine, name: String, scale: Int) {
        val page = ByteArrayOutputStream().also { picture("page").compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val (png, time) = measureTimedValue { PageImage.enlarge(page, engine, scale) {} }
        val ours = requireNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
        assertEquals(560 * scale to 280 * scale, ours.width to ours.height)
        val reference = picture("${name}_x$scale")
        // At 2× the whole page; at 3× and 4× the part where four tiles meet.
        val area = if (scale == 2) Rect(0, 0, ours.width, ours.height) else Rect(190 * scale, 190 * scale, 290 * scale, 280 * scale)
        assertEquals(area.width() to area.height(), reference.width to reference.height)

        val count = area.width() * area.height()
        val a = IntArray(count).also { ours.getPixels(it, 0, area.width(), area.left, area.top, area.width(), area.height()) }
        val b = IntArray(count).also { reference.getPixels(it, 0, area.width(), 0, 0, area.width(), area.height()) }
        var largest = 0
        var far = 0
        for (i in 0 until count) for (shift in intArrayOf(0, 8, 16)) {
            val difference = abs(((a[i] ushr shift) and 255) - ((b[i] ushr shift) and 255))
            largest = maxOf(largest, difference)
            if (difference > 2) far++
        }
        val share = far * 100.0 / (count * 3)
        Log.i("UpscaleOutput", "$name ${scale}x: largest difference $largest, ${"%.3f".format(share)} % over 2, in $time")
        assertTrue("$name ${scale}x differs by up to $largest, $share % over 2", largest <= 8 && share < 0.5)
    }
}
