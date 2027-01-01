package app.comicly.upscale

import android.graphics.Bitmap
import android.os.Process
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.ForkJoinWorkerThread
import java.util.stream.IntStream

/** A page's pixels, read piece by piece as opaque ARGB. */
internal interface PixelSource {
    val width: Int
    val height: Int

    /** Reads a rectangle inside the page into [into], row after row from index 0. */
    fun read(into: IntArray, left: Int, top: Int, width: Int, height: Int)
}

/** A decoded image. See-through parts become white, like paper. */
internal class BitmapPixels(private val bitmap: Bitmap) : PixelSource {
    override val width get() = bitmap.width
    override val height get() = bitmap.height

    override fun read(into: IntArray, left: Int, top: Int, width: Int, height: Int) {
        bitmap.getPixels(into, 0, width, left, top, width, height)
        if (!bitmap.hasAlpha()) return
        for (i in 0 until width * height) into[i] = onWhite(into[i])
    }

    private fun onWhite(argb: Int): Int {
        val alpha = argb ushr 24
        if (alpha == 255) return argb
        fun channel(shift: Int) = (((argb ushr shift) and 255) * alpha + 255 * (255 - alpha) + 127) / 255
        return argb(channel(16), channel(8), channel(0))
    }
}

/** Takes finished rows of the enlarged page, top to bottom: [rows] rows of ARGB from index 0. */
internal fun interface RowSink {
    fun add(argb: IntArray, rows: Int)
}

/** Turns a page into an enlarged one. Not thread-safe; an engine stays on the thread that opened it. */
internal interface PageEngine : AutoCloseable {
    /** The screen can't be drawn while a tile runs, so tiles wait until nothing moves ([ScreenMotion]). */
    val holdsUpDrawing: Boolean get() = false

    /**
     * Enlarges [page] [scale] times (2, 3 or 4). [step] runs before each tile and may throw to stop.
     */
    fun run(page: PixelSource, scale: Int, sink: RowSink, step: () -> Unit)
}

internal fun argb(r: Int, g: Int, b: Int): Int = (255 shl 24) or (r shl 16) or (g shl 8) or b

/** A 0–1 value as a byte; anything outside (or NaN) ends at the nearest end. */
internal fun toByte(unit: Float): Int = (unit * 255f + 0.5f).toInt().coerceIn(0, 255)

/** Runs [body] for 0 until [count] on [Workers] and waits. */
internal inline fun parallel(count: Int, crossinline body: (Int) -> Unit) {
    // A parallel stream started inside a pool stays on that pool's threads.
    Workers.pool.submit { IntStream.range(0, count).parallel().forEach { body(it) } }.get()
}

/**
 * A few threads that give way to everything that draws. The usual pool has one on every core, as important as
 * the screen's own: turning a page then waits for the packing of another one.
 */
internal object Workers {
    /** Just above what Android counts as background, which would leave them the slowest cores only. */
    const val PRIORITY = Process.THREAD_PRIORITY_BACKGROUND - 1

    val pool = ForkJoinPool(
        (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4),
        { pool ->
            object : ForkJoinWorkerThread(pool) {
                override fun onStart() {
                    super.onStart()
                    yieldToDrawing()
                }
            }
        },
        null,
        false,
    )

    /** For the thread that calls it. */
    fun yieldToDrawing() {
        runCatching { Process.setThreadPriority(PRIORITY) }
    }
}

/** Averages rows that are 4/3 too large in both directions down to 3× (whole blocks of 4×4 to 3×3). */
internal object FourToThree {
    // How much of each of the 4 pixels one of the 3 covers, in quarters of its size.
    private val weights = arrayOf(intArrayOf(3, 1, 0, 0), intArrayOf(0, 2, 2, 0), intArrayOf(0, 0, 1, 3))

    fun shrink(argb: IntArray, width: Int, rows: Int): IntArray {
        require(width % 4 == 0 && rows % 4 == 0)
        val smallWidth = width / 4 * 3
        val out = IntArray(smallWidth * (rows / 4 * 3))
        parallel(rows / 4 * 3) { y ->
            val wy = weights[y % 3]
            val top = y / 3 * 4
            for (x in 0 until smallWidth) {
                val wx = weights[x % 3]
                val left = x / 3 * 4
                var r = 0
                var g = 0
                var b = 0
                for (j in 0..3) {
                    if (wy[j] == 0) continue
                    for (i in 0..3) {
                        val w = wx[i] * wy[j]
                        if (w == 0) continue
                        val c = argb[(top + j) * width + left + i]
                        r += ((c ushr 16) and 255) * w
                        g += ((c ushr 8) and 255) * w
                        b += (c and 255) * w
                    }
                }
                out[y * smallWidth + x] = argb((r + 8) shr 4, (g + 8) shr 4, (b + 8) shr 4)
            }
        }
        return out
    }
}
