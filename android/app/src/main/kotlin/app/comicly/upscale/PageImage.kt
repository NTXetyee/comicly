package app.comicly.upscale

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.unit.IntSize

/** Encoded page images (JPEG, PNG, WebP …) through an engine. */
internal object PageImage {
    /** The page's size without decoding it, or null when it's no image. */
    fun size(image: ByteArray): IntSize? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
        return IntSize(bounds.outWidth, bounds.outHeight).takeIf { it.width > 0 && it.height > 0 }
    }

    /** The page enlarged, as a PNG. [step] runs before each tile and may throw to stop. */
    fun enlarge(image: ByteArray, engine: PageEngine, scale: Int, step: () -> Unit): ByteArray {
        val options = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(image, 0, image.size, options)) { "Not an image" }
        try {
            val png = PngWriter(bitmap.width * scale, bitmap.height * scale)
            engine.run(BitmapPixels(bitmap), scale, png, step)
            return png.finish()
        } finally {
            bitmap.recycle()
        }
    }
}
