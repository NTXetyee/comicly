package app.comicly.upscale

import app.comicly.core.CoreException
import app.comicly.core.Page
import app.comicly.core.UpscaleKey
import app.comicly.data.CoreGateway
import app.comicly.data.PageFiles
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Upscaling while reading (design chapter 5, port of the Windows LiveUpscaler): the page on screen
 * first, then the pages ahead in the order the core gives. Results go to the core's cache and come
 * back through [onReady]. One page runs at a time; a new schedule drops pages that aren't wanted
 * any more. Used from [scope]'s thread (the main thread).
 */
class LiveUpscaler(
    private val core: CoreGateway,
    private val upscaler: Upscaler,
    private val files: PageFiles,
    private val scope: CoroutineScope,
    private val onReady: (UpscaleKey, File) -> Unit,
) {
    /** [again]: whatever the cache holds is out of date. */
    data class Request(val page: Page, val key: UpscaleKey, val skipTallerThan: Int, val again: Boolean = false)

    private val queue = ArrayDeque<Request>()

    /** Too tall, or failed: shown as they are. */
    private val skipped = HashSet<Request>()
    private var running: Pair<Request, Job>? = null

    /** Replaces what is waiting. A running page that is still wanted goes on. */
    fun schedule(requests: List<Request>) {
        val wanted = requests.filter { it !in skipped }
        val current = running
        queue.clear()
        queue += wanted.filter { it != current?.first }
        if (current != null && current.first !in wanted) current.second.cancel()
        next()
    }

    private fun next() {
        if (running != null) return
        val request = queue.removeFirstOrNull() ?: return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                upscaled(request)?.let { onReady(request.key, it) }
            } catch (_: CoreException) {
                skipped += request
            } catch (_: IOException) {
                // The page itself couldn't be loaded: the reader says so where it is shown.
            } finally {
                running = null
                next()
            }
        }
        running = request to job
        job.start()
    }

    private suspend fun upscaled(request: Request): File? {
        if (!request.again) core.call { upscaleCached(request.key) }?.let { return File(it) }
        val image = files.get(request.page)
        val bytes = withContext(Dispatchers.IO) { image.readBytes() }
        return when (val outcome = upscaler.upscale(bytes, request.key.model, request.key.scale.toInt(), request.skipTallerThan)) {
            is Upscaler.Outcome.Done -> File(core.call { upscaleStore(request.key, outcome.png) })
            Upscaler.Outcome.Unavailable -> null
            Upscaler.Outcome.Skipped, Upscaler.Outcome.Failed -> {
                skipped += request
                null
            }
        }
    }
}
