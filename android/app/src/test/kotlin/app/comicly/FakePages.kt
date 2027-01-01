package app.comicly

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import app.comicly.data.PageException
import app.comicly.data.PageFetcher
import app.comicly.data.PageFiles
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers

/** Reader pages drawn from their address: no network, and each page looks different. */
class FakePages(
    /** Size of a page by its place in the chapter; null for one that fails to load. */
    val size: (page: Int) -> Pair<Int, Int>? = { 800 to 1200 },
) : PageFetcher {
    val fetched = mutableListOf<String>()

    override suspend fun fetch(url: String, headers: Map<String, String>, into: File) {
        fetched += url
        val number = Regex("(\\d+)\\D*$").find(url)?.groupValues?.get(1)?.toInt() ?: 1
        val (width, height) = size(number - 1) ?: throw PageException("Refused")
        val bitmap = draw(number, width, height)
        into.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun draw(number: Int, width: Int, height: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(244, 241, 232))
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 5f; color = Color.BLACK }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        // Rows of two panels, 400 px each, whatever the height: tall pages show whether pieces line up.
        var top = 24f
        var row = 0
        while (top < height - 60) {
            val bottom = minOf(top + 376f, height - 24f)
            val split = width * (if ((row + number) % 2 == 0) 0.42f else 0.6f)
            listOf(RectF(24f, top, split - 8, bottom), RectF(split + 8, top, width - 24f, bottom)).forEachIndexed { i, panel ->
                fill.color = Color.HSVToColor(floatArrayOf((number * 47f + row * 23 + i * 90) % 360, 0.18f, 0.86f))
                canvas.drawRect(panel, fill)
                canvas.drawRect(panel, line)
                canvas.drawCircle(panel.centerX(), panel.centerY(), 60f, line)
            }
            top += 400f
            row++
        }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 120f; color = Color.BLACK; textAlign = Paint.Align.CENTER }
        canvas.drawText(number.toString(), width / 2f, height / 2f + 40, text)
        return bitmap
    }
}

fun testPages(fetcher: PageFetcher = FakePages(), io: CoroutineDispatcher = Dispatchers.Unconfined): PageFiles =
    PageFiles(Files.createTempDirectory("pages").toFile().apply { deleteOnExit() }, fetcher, io)
