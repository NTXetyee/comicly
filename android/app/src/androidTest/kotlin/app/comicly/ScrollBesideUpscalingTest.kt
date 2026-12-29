package app.comicly

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.comicly.core.UpscaleModel
import app.comicly.upscale.Upscaler
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How well the reader scrolls and turns pages while pages are upscaled without a break. A measurement for a real
 * phone, run by `android/tools/scroll-beside-upscaling.sh`, which opens the reader: Compose's own test rule would
 * drive the app's drawing clock, and there would be nothing left to measure. The lines are in the log under
 * "ScrollBeside".
 */
@RunWith(AndroidJUnit4::class)
class ScrollBesideUpscalingTest {
    @get:Rule val rule = ActivityScenarioRule(MainActivity::class.java)
    private lateinit var activity: MainActivity
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /** A page of real size with lines and screentone. */
    private val page: ByteArray by lazy {
        val bitmap = Bitmap.createBitmap(1200, 1700, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { drawColor(Color.WHITE) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 3f }
        for (i in 0 until 170) canvas.drawLine(0f, i * 20f, 1200f, i * 20f - 300f, paint)
        for (x in 0 until 100) for (y in 0 until 100) canvas.drawCircle(600f + x * 6, 900f + y * 6, 1.8f, paint)
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private class Frame(val vsync: Long, val total: Long, val deadline: Long, val ui: Long, val gpu: Long)

    private fun frames(during: () -> Unit): List<Frame> {
        val frames = ArrayList<Frame>()
        val thread = HandlerThread("frames").apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            frames += Frame(
                m.getMetric(FrameMetrics.VSYNC_TIMESTAMP), m.getMetric(FrameMetrics.TOTAL_DURATION), m.getMetric(FrameMetrics.DEADLINE),
                m.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) + m.getMetric(FrameMetrics.DRAW_DURATION) + m.getMetric(FrameMetrics.ANIMATION_DURATION) + m.getMetric(FrameMetrics.INPUT_HANDLING_DURATION),
                m.getMetric(FrameMetrics.GPU_DURATION),
            )
        }
        val window = activity.window
        instrumentation.runOnMainSync { window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
        during()
        instrumentation.runOnMainSync { window.removeOnFrameMetricsAvailableListener(listener) }
        thread.quitSafely()
        thread.join()
        return frames
    }

    // Straight to the app's window: through the system, a notification on top would catch it.
    private fun touch(action: Int, down: Long, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        activity.window.decorView.post {
            activity.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    /** A finger, at the pace a finger moves: a point every 8 ms. */
    private fun swipe(x: Float, from: Float, to: Float, millis: Int) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, down, x, from)
        val steps = millis / 8
        for (i in 1..steps) {
            val wait = down + i * 8L - SystemClock.uptimeMillis()
            if (wait > 0) Thread.sleep(wait)
            touch(MotionEvent.ACTION_MOVE, down, x, from + (to - from) * i / steps)
        }
        touch(MotionEvent.ACTION_UP, down, x, to)
    }

    private fun tapAt(x: Float, y: Float) {
        val down = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, down, x, y)
        Thread.sleep(30)
        touch(MotionEvent.ACTION_UP, down, x, y)
    }

    private fun report(what: String, frames: List<Frame>, pages: Int) {
        val refresh = 1e9 / activity.display.refreshRate
        fun ms(values: List<Long>, at: Double) = "%.1f".format(values.sorted().let { it[((it.size - 1) * at).toInt()] } / 1e6)
        val gaps = frames.zipWithNext { a, b -> b.vsync - a.vsync }.filter { it in 1 until 250_000_000 }
        val missed = gaps.sumOf { ((it / refresh) + 0.5).toInt() - 1 }
        val late = frames.count { it.total > it.deadline }
        val total = frames.map { it.total }
        Log.i(
            "ScrollBeside",
            "$what: ${frames.size} frames, late $late (${"%.1f".format(late * 100.0 / frames.size)} %), missed refreshes $missed, " +
                "total ms 50/90/99/max ${ms(total, 0.5)}/${ms(total, 0.9)}/${ms(total, 0.99)}/${ms(total, 1.0)}, " +
                "ui 99 ${ms(frames.map { it.ui }, 0.99)}, gpu 99 ${ms(frames.map { it.gpu }, 0.99)}, pages upscaled $pages",
        )
    }

    /** Upscales the page over and over while [block] runs; how many got done. */
    private fun beside(model: UpscaleModel?, block: () -> Unit): Int {
        val on = AtomicBoolean(model != null)
        val done = AtomicInteger()
        val worker = thread {
            while (on.get()) {
                val outcome = runBlocking { Upscaler.of(activity).upscale(page, model!!, 2, 0) }
                if (outcome is Upscaler.Outcome.Done) done.incrementAndGet() else Log.i("ScrollBeside", "Not upscaled: $outcome")
            }
        }
        // The model is loaded and at work before the first frame counts.
        if (model != null) Thread.sleep(2500)
        val before = done.get()
        block()
        return (done.get() - before).also {
            on.set(false)
            worker.join()
        }
    }

    /** Waits until the script says that the reader is on the screen in the mode [name]. */
    private fun waitForReader(name: String) {
        val sign = File(activity.getExternalFilesDir(null), "go-$name")
        Log.i("ScrollBeside", "Waiting for $name")
        val end = SystemClock.uptimeMillis() + 120_000
        while (!sign.exists()) {
            check(SystemClock.uptimeMillis() < end) { "The reader wasn't opened in mode $name" }
            Thread.sleep(200)
        }
        sign.delete()
    }

    @Test
    fun scrolling_and_turning() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("measure") == "true")
        rule.scenario.onActivity { activity = it }
        runBlocking { Upscaler.of(activity).ensureProbed() }
        val w = activity.window.decorView.width.toFloat()
        val h = activity.window.decorView.height.toFloat()
        val strip = {
            repeat(4) {
                for ((from, to) in listOf(0.7f to 0.3f, 0.3f to 0.7f)) {
                    repeat(3) { swipe(w / 2, h * from, h * to, 160) }
                    Thread.sleep(600)
                }
            }
        }
        val turns = {
            repeat(4) {
                for (x in listOf(0.95f, 0.05f)) repeat(3) {
                    tapAt(w * x, h / 2)
                    Thread.sleep(260)
                }
            }
        }
        for ((what, move) in listOf("strip" to strip, "turns" to turns)) {
            waitForReader(what)
            // Everything on screen is loaded and decoded once.
            move()
            // How fast it is while nothing moves: giving way must cost nothing then.
            if (what == "strip") for (model in listOf(UpscaleModel.ANIME4_K, UpscaleModel.ANIME_VIDEO_V3)) {
                val start = SystemClock.uptimeMillis()
                val pages = beside(model) { Thread.sleep(9000) }
                Log.i("ScrollBeside", "$what, at rest, $model: $pages pages in 9 s (the last one ended after ${SystemClock.uptimeMillis() - start} ms)")
            }
            for (model in listOf(null, UpscaleModel.ANIME4_K, UpscaleModel.ANIME_VIDEO_V3, null)) {
                var frames = emptyList<Frame>()
                val pages = beside(model) { frames = frames(move) }
                report("$what, ${model ?: "no upscaling"}", frames, pages)
            }
            Log.i("ScrollBeside", "Done $what")
        }
    }
}
