package app.comicly.files

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.core.graphics.createBitmap
import app.comicly.core.PdfReader
import app.comicly.core.ownPage
import java.io.File
import java.io.OutputStream
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Android's own PDF drawing, for the core and for pages. */
object PdfPages : PdfReader {
    /** Enough for a tablet's width; upscaling and zoom do the rest. */
    private const val WIDTH = 1600f
    private const val MOST_PIXELS = 12_000_000f

    /** 0 when it can't be opened (damaged, or it needs a password). Called by the core: nothing may be thrown. */
    override fun pageCount(path: String): UInt = runCatching { open(path) { it.pageCount.toUInt() } }.getOrDefault(0u)

    private fun <T> open(path: String, block: (PdfRenderer) -> T): T =
        // One renderer per call: it draws one page at a time and isn't safe to share.
        ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY).use { file -> PdfRenderer(file).use(block) }

    /** Draws a page [width] pixels wide. */
    fun draw(path: String, page: Int, width: Float = WIDTH): Bitmap = open(path) { pdf ->
        pdf.openPage(page).use {
            val scale = min(width / it.width, sqrt(MOST_PIXELS / (it.width.toFloat() * it.height)))
            createBitmap((it.width * scale).roundToInt().coerceAtLeast(1), (it.height * scale).roundToInt().coerceAtLeast(1)).apply {
                // Paper: PDFs leave it out.
                eraseColor(Color.WHITE)
                it.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }
}

/** Pages and covers of the reader's own files, by the addresses the core gives them. */
object OwnPages {
    private const val ARCHIVE = "comicly-file"
    private const val PDF = "comicly-pdf"

    fun has(url: String): Boolean = url.startsWith("$ARCHIVE:") || url.startsWith("$PDF:")

    /** Writes the picture; a PDF page is drawn at most [pdfWidth] wide. */
    fun write(url: String, to: OutputStream, pdfWidth: Float = 1600f) {
        if (url.startsWith("$ARCHIVE:")) {
            to.write(ownPage(url))
            return
        }
        val address = Uri.parse(url)
        val bitmap = PdfPages.draw(requireNotNull(address.path), requireNotNull(address.getQueryParameter("page")).toInt(), pdfWidth)
        bitmap.compress(Bitmap.CompressFormat.JPEG, 94, to)
        bitmap.recycle()
    }
}
