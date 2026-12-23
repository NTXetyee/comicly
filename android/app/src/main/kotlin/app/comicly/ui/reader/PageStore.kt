package app.comicly.ui.reader

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import android.util.LruCache
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import app.comicly.core.Page
import app.comicly.data.PageFiles
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How far a page of the open chapter is. */
sealed interface PageLoad {
    data object Loading : PageLoad
    data class Ready(val file: File, val size: IntSize) : PageLoad
    data object Failed : PageLoad
}

/**
 * The open chapter's pages: their files and sizes ([load], observable), their upscaled versions
 * where there are some ([image]), and the decoded pieces of both. A page keeps the size of its own
 * file, so nothing moves when the upscaled one takes its place.
 * Used from the main thread; loading and decoding run elsewhere.
 */
class PageStore(
    private val files: PageFiles,
    private val scope: CoroutineScope,
    bitmapBudget: Int = 128 * 1024 * 1024,
    private val decoding: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(3),
) {
    private data class Key(val url: String, val file: String, val area: IntRect, val sample: Int)

    private val loads = mutableStateMapOf<Int, PageLoad>()
    private val upscaled = mutableStateMapOf<Int, PageLoad.Ready>()
    private val jobs = HashMap<Int, Job>()
    private var pages: List<Page> = emptyList()
    private val bitmaps = object : LruCache<Key, ImageBitmap>(bitmapBudget) {
        override fun sizeOf(key: Key, value: ImageBitmap) = value.width * value.height * 4
    }

    /** Called on the main thread when a page's size becomes known. */
    var onSize: (page: Int, size: IntSize) -> Unit = { _, _ -> }

    /** Called on the main thread when a page is loaded again from its source. */
    var onReload: (page: Int) -> Unit = {}

    /** Starts a chapter: forgets the last one's pages. Pages already on the device get their size right away. */
    fun open(chapterPages: List<Page>) {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        loads.clear()
        upscaled.clear()
        pages = chapterPages
        files.prefetch(emptyList())
        jobs[-1] = scope.launch {
            chapterPages.forEachIndexed { index, page ->
                if (index !in jobs) {
                    val ready = withContext(decoding) { files.existing(page)?.let(::ready) }
                    if (ready != null && index !in loads) set(index, ready)
                }
            }
        }
    }

    /** Null until the page was asked for with [want]. Reading it in composition follows its changes. */
    fun load(index: Int): PageLoad? = loads[index]

    fun size(index: Int): IntSize? = (loads[index] as? PageLoad.Ready)?.size

    /** What is drawn for a loaded page: its upscaled version, or its own file. */
    fun image(index: Int): PageLoad.Ready? = (loads[index] as? PageLoad.Ready)?.let { upscaled[index] ?: it }

    fun isUpscaled(index: Int): Boolean = index in upscaled

    /** Shows [file], page [index] enlarged, in the page's place. */
    suspend fun setUpscaled(index: Int, file: File) {
        val page = pages.getOrNull(index) ?: return
        val ready = withContext(decoding) { ready(file) } ?: return
        if (pages.getOrNull(index) === page) upscaled[index] = ready
    }

    /** Back to the pages' own files. */
    fun clearUpscaled() = upscaled.clear()

    /** The upscaled file is gone or broken (the cache has a limit). False when [image] is the page's own file. */
    fun dropUpscaled(index: Int, image: PageLoad.Ready): Boolean {
        if (image == loads[index]) return false
        if (upscaled[index] == image) upscaled.remove(index)
        return true
    }

    val sizes: List<IntSize> get() = loads.values.mapNotNull { (it as? PageLoad.Ready)?.size }

    /** The page is on screen: load it before anything else. */
    fun want(index: Int) {
        val page = pages.getOrNull(index)?.takeIf { it.url != null } ?: return
        if (loads[index] is PageLoad.Ready || jobs[index]?.isActive == true) return
        loads[index] = PageLoad.Loading
        jobs[index] = scope.launch {
            val load = try {
                withContext(decoding) { ready(files.get(page)) } ?: PageLoad.Failed
            } catch (e: CancellationException) {
                // Dropped with its chapter, or the load it shared was dropped.
                if (pages.getOrNull(index) !== page) throw e
                PageLoad.Failed
            } catch (_: Exception) {
                PageLoad.Failed
            }
            if (pages.getOrNull(index) === page) set(index, load)
        }
    }

    /** Loads pages ahead of the reader. */
    fun prefetch(indices: Iterable<Int>) = files.prefetch(indices.mapNotNull { pages.getOrNull(it) })

    /** Loads the page again from its source. */
    fun reload(index: Int) {
        val page = pages.getOrNull(index) ?: return
        jobs.remove(index)?.cancel()
        bitmaps.snapshot().keys.filter { it.url == page.url }.forEach(bitmaps::remove)
        files.evict(page)
        loads.remove(index)
        upscaled.remove(index)
        want(index)
        onReload(index)
    }

    private fun set(index: Int, load: PageLoad) {
        if (load is PageLoad.Ready) onSize(index, load.size)
        loads[index] = load
    }

    private fun ready(file: File): PageLoad.Ready? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        return PageLoad.Ready(file, IntSize(bounds.outWidth, bounds.outHeight))
    }

    /** A decoded piece that is still in memory; [area] is in [image]'s own pixels. */
    fun cached(index: Int, image: PageLoad.Ready, area: IntRect, sample: Int): ImageBitmap? =
        pages.getOrNull(index)?.url?.let { bitmaps[Key(it, image.file.path, area, sample)] }

    /** Decodes a piece of a page's [image]; null when the file can't be decoded. */
    suspend fun decode(index: Int, image: PageLoad.Ready, area: IntRect, sample: Int): ImageBitmap? {
        cached(index, image, area, sample)?.let { return it }
        val url = pages.getOrNull(index)?.url ?: return null
        val bitmap = withContext(decoding) { decodeRow(image.file, image.size, area, sample) } ?: return null
        return bitmap.asImageBitmap().also { bitmaps.put(Key(url, image.file.path, area, sample), it) }
    }

    companion object {
        /** Memory for decoded pages, by how much the device has. */
        fun bitmapBudget(context: Context): Int {
            val info = ActivityManager.MemoryInfo()
            context.getSystemService(ActivityManager::class.java).getMemoryInfo(info)
            return (info.totalMem / 32).coerceIn(48L * 1024 * 1024, 256L * 1024 * 1024).toInt()
        }

        private fun decodeRow(file: File, size: IntSize, row: IntRect, sample: Int): Bitmap? {
            val whole = row.top == 0 && row.height == size.height
            // Bitmaps in graphics memory draw without an upload; older versions had bugs with them.
            val configs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                listOf(Bitmap.Config.HARDWARE, Bitmap.Config.ARGB_8888)
            } else {
                listOf(Bitmap.Config.ARGB_8888)
            }
            return configs.firstNotNullOfOrNull { config ->
                val options = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = config }
                runCatching {
                    if (whole) BitmapFactory.decodeFile(file.path, options) else decodeRegion(file, row, options)
                }.getOrNull()
            } ?: if (whole) null else runCatching { cutRow(file, size, row, sample) }.getOrNull()
        }

        private fun decodeRegion(file: File, row: IntRect, options: BitmapFactory.Options): Bitmap? {
            @Suppress("DEPRECATION")
            val decoder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(file.path)
            } else {
                BitmapRegionDecoder.newInstance(file.path, false)
            }
            return try {
                decoder.decodeRegion(Rect(row.left, row.top, row.right, row.bottom), options)
            } finally {
                decoder.recycle()
            }
        }

        /** For formats without region decoding (GIF, AVIF on some versions). */
        private fun cutRow(file: File, size: IntSize, row: IntRect, sample: Int): Bitmap? {
            val all = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
            val scale = all.height.toFloat() / size.height
            val top = (row.top * scale).toInt()
            val bottom = (row.bottom * scale).toInt().coerceAtMost(all.height)
            return Bitmap.createBitmap(all, 0, top, all.width, bottom - top)
        }
    }
}
