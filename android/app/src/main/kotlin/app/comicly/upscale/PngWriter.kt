package app.comicly.upscale

import java.io.ByteArrayOutputStream
import java.util.zip.Adler32
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Writes an 8-bit RGB PNG from rows as they are finished, so an enlarged page is never held as
 * plain pixels. Strips are compressed on all cores (like pigz): Android's own encoder uses one and
 * takes seconds for a page. The pixels decode to exactly the input.
 */
internal class PngWriter(private val width: Int, private val height: Int) : RowSink {
    private class Strip(val data: ByteArray, val adler: Long, val rawLength: Long)

    private val out = ByteArrayOutputStream(width * height / 2 + 1024)
    private val above = IntArray(width)
    private var written = 0
    private var adler = 1L

    init {
        out.write(SIGNATURE)
        val header = ByteArray(13)
        int32(header, 0, width)
        int32(header, 4, height)
        header[8] = 8 // bits per channel
        header[9] = 2 // RGB
        chunk("IHDR", header)
        chunk("IDAT", byteArrayOf(0x78, 0x01)) // zlib header; strips and the checksum follow as more IDATs
    }

    override fun add(argb: IntArray, rows: Int) {
        require(rows > 0 && written + rows <= height)
        val strips = arrayOfNulls<Strip>((rows + STRIP_ROWS - 1) / STRIP_ROWS)
        val ends = written + rows == height
        parallel(strips.size) { i ->
            val first = i * STRIP_ROWS
            strips[i] = compress(argb, first, minOf(STRIP_ROWS, rows - first), last = ends && i == strips.lastIndex)
        }
        for (strip in strips) {
            chunk("IDAT", strip!!.data)
            adler = combine(adler, strip.adler, strip.rawLength)
        }
        argb.copyInto(above, 0, (rows - 1) * width, rows * width)
        written += rows
    }

    fun finish(): ByteArray {
        check(written == height) { "$written of $height rows" }
        val sum = ByteArray(4)
        int32(sum, 0, adler.toInt())
        chunk("IDAT", sum)
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }

    private fun compress(argb: IntArray, first: Int, rows: Int, last: Boolean): Strip {
        val stride = 1 + 3 * width
        val raw = ByteArray(rows * stride)
        for (r in 0 until rows) filter(argb, first + r, raw, r * stride)
        val deflater = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        try {
            deflater.setInput(raw)
            if (last) deflater.finish()
            val data = ByteArrayOutputStream(raw.size / 4 + 64)
            val buffer = ByteArray(32 * 1024)
            // A sync flush ends on a whole byte without ending the stream, so the next strip can follow.
            val flush = if (last) Deflater.NO_FLUSH else Deflater.SYNC_FLUSH
            while (true) {
                val n = deflater.deflate(buffer, 0, buffer.size, flush)
                data.write(buffer, 0, n)
                if (if (last) deflater.finished() else n < buffer.size) break
            }
            return Strip(data.toByteArray(), Adler32().apply { update(raw) }.value, raw.size.toLong())
        } finally {
            deflater.end()
        }
    }

    /** One row as the difference to the row above it (PNG filter "Up"). */
    private fun filter(argb: IntArray, row: Int, raw: ByteArray, at: Int) {
        val top = written + row == 0
        val before = if (row == 0) above else argb
        var s = row * width
        var a = if (row == 0) 0 else s - width
        var t = at
        raw[t++] = 2
        repeat(width) {
            val c = argb[s++]
            val b = if (top) 0 else before[a++]
            raw[t++] = ((c shr 16) - (b shr 16)).toByte()
            raw[t++] = ((c shr 8) - (b shr 8)).toByte()
            raw[t++] = (c - b).toByte()
        }
    }

    private fun chunk(type: String, data: ByteArray) {
        val name = type.toByteArray(Charsets.US_ASCII)
        val number = ByteArray(4)
        int32(number, 0, data.size)
        out.write(number)
        out.write(name)
        out.write(data)
        val crc = CRC32().apply { update(name); update(data) }
        int32(number, 0, crc.value.toInt())
        out.write(number)
    }

    companion object {
        private const val STRIP_ROWS = 64
        private const val ADLER_BASE = 65521L
        private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

        private fun int32(into: ByteArray, at: Int, value: Int) {
            for (i in 0..3) into[at + i] = (value ushr (24 - 8 * i)).toByte()
        }

        /** The Adler-32 of two pieces after each other, from theirs (zlib's adler32_combine). */
        private fun combine(first: Long, second: Long, secondLength: Long): Long {
            val length = secondLength % ADLER_BASE
            val a1 = first and 0xFFFF
            val a = (a1 + (second and 0xFFFF) + ADLER_BASE - 1) % ADLER_BASE
            val b = ((first ushr 16) + (second ushr 16) + length * (a1 + ADLER_BASE - 1)) % ADLER_BASE
            return (b shl 16) or a
        }
    }
}
