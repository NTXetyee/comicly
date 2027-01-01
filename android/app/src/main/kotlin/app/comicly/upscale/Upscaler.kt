package app.comicly.upscale

import android.app.Application
import android.content.Context
import android.util.Log
import app.comicly.BuildConfig
import app.comicly.core.UpscaleModel
import java.util.WeakHashMap
import java.util.concurrent.Executors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Opens engines on this device. */
internal interface Engines {
    fun animeVideo(device: UpscaleDevice): PageEngine
    fun anime4k(): PageEngine
}

/**
 * Upscales page images on this device (design chapter 5, port of the Windows Upscaler). The core
 * decides what to upscale next and keeps the results; this turns page bytes into an enlarged PNG,
 * one page at a time.
 */
class Upscaler internal constructor(
    private val prober: Prober,
    private val store: ProbeStore,
    private val engines: Engines,
    testing: Boolean = false,
    private val idleMs: Long = 30_000,
) {
    sealed interface Outcome {
        class Done(val png: ByteArray) : Outcome

        /** Taller than "Skip pages taller than", or too large once upscaled: the page stays as it is. */
        data object Skipped : Outcome

        /** Nothing here can run that model now. */
        data object Unavailable : Outcome
        data object Failed : Outcome
    }

    private val _status = MutableStateFlow(UpscaleStatus(testing = testing))
    val status: StateFlow<UpscaleStatus> = _status.asStateFlow()

    // OpenGL and LiteRT objects stay on the thread that made them.
    private val thread: ExecutorCoroutineDispatcher =
        Executors.newSingleThreadExecutor { work ->
            Thread({ Workers.yieldToDrawing(); work.run() }, "upscaler").apply { isDaemon = true }
        }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val probeGate = Mutex()
    private val gate = Mutex()
    private var idle: Job? = null
    private var failures = 0

    // Only touched on [thread].
    private var engine: PageEngine? = null
    private var engineFor: Pair<UpscaleModel, UpscaleDevice?>? = null

    /** Tests this device unless that was done for this version of the app and the system. */
    suspend fun ensureProbed() {
        if (_status.value.probe != null) return
        probeGate.withLock { if (_status.value.probe == null) test() }
    }

    /** The same, in the background a little after the app opened. */
    fun probeSoon(): Job = scope.launch {
        delay(PROBE_DELAY_MS)
        ensureProbed()
    }

    private suspend fun test() {
        val kept = withContext(Dispatchers.IO) { store.read() }
        if (kept != null && (!kept.unlucky || kept.tries >= MAX_TRIES)) {
            _status.update { it.copy(probe = kept) }
            return
        }
        _status.update { it.copy(probing = true) }
        try {
            val probe = prober.probeDevice().copy(tries = (kept?.tries ?: 0) + 1)
            Log.i(TAG, "This device: $probe")
            withContext(Dispatchers.IO) { store.write(probe) }
            _status.update { it.copy(probe = probe) }
        } finally {
            _status.update { it.copy(probing = false) }
        }
    }

    /**
     * Upscales an encoded page to [scale] times its size (2, 3 or 4) with [model], or the other
     * model where only that can run. Cancelling stops before the next tile.
     */
    suspend fun upscale(image: ByteArray, model: UpscaleModel, scale: Int, skipTallerThan: Int): Outcome {
        val resolved = _status.value.resolve(model) ?: return Outcome.Unavailable
        val size = withContext(Dispatchers.IO) { PageImage.size(image) } ?: return Outcome.Failed
        if (skipTallerThan in 1 until size.height || maxOf(size.width, size.height) * scale > MAX_SIDE) return Outcome.Skipped
        return gate.withLock {
            idle?.cancel()
            try {
                withContext(thread) {
                    val job = coroutineContext
                    val engine = engineFor(resolved)
                    Outcome.Done(
                        PageImage.enlarge(image, engine, scale) {
                            job.ensureActive()
                            if (engine.holdsUpDrawing) ScreenMotion.waitUntilStill { job.ensureActive() }
                        },
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(e)
            } catch (e: OutOfMemoryError) {
                failed(e)
            } finally {
                closeWhenIdle()
            }
        }
    }

    private fun engineFor(model: UpscaleModel): PageEngine {
        val device = if (model == UpscaleModel.ANIME_VIDEO_V3) _status.value.device else null
        engine?.takeIf { engineFor == model to device }?.let { return it }
        closeEngine()
        val opened = when (model) {
            UpscaleModel.ANIME4_K -> engines.anime4k()
            UpscaleModel.ANIME_VIDEO_V3 -> engines.animeVideo(checkNotNull(device))
        }
        engine = opened
        engineFor = model to device
        return opened
    }

    /** The page's original stays on screen. A lost GPU opens again for the next page. */
    private suspend fun failed(error: Throwable): Outcome {
        Log.w(TAG, "A page couldn't be upscaled", error)
        withContext(thread) { closeEngine() }
        if (++failures >= MAX_FAILURES) _status.update { it.copy(stopped = true) }
        return Outcome.Failed
    }

    /** A model holds a lot of memory: it goes when nothing was upscaled for a while. */
    private fun closeWhenIdle() {
        idle = scope.launch {
            delay(idleMs)
            gate.withLock { withContext(thread) { closeEngine() } }
        }
    }

    private fun closeEngine() {
        runCatching { engine?.close() }.onFailure { Log.w(TAG, "Closing an engine failed", it) }
        engine = null
        engineFor = null
    }

    companion object {
        private const val TAG = "Upscale"

        /** The largest side of an upscaled page: what WebP and one texture hold. */
        private const val MAX_SIDE = 16383

        private const val MAX_FAILURES = 10

        /** A device whose test keeps failing isn't tested again at every start. */
        private const val MAX_TRIES = 3

        /** The first screen comes first. */
        private const val PROBE_DELAY_MS = 2_000L

        private val instances = WeakHashMap<Application, Upscaler>()

        /** The app's upscaler. */
        @Synchronized
        fun of(context: Context): Upscaler {
            val app = context.applicationContext as Application
            return instances.getOrPut(app) {
                Upscaler(ServiceProber(app), PrefsProbeStore(app), DeviceEngines(app), testing = BuildConfig.DEV_TOOLS)
            }
        }
    }
}

private class DeviceEngines(private val context: Context) : Engines {
    override fun animeVideo(device: UpscaleDevice) = AnimeVideo(holdsUpDrawing = device == UpscaleDevice.GPU) { LiteRtModel.open(context, it, device) }
    override fun anime4k() = Anime4K.open(context.assets)
}
