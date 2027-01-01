package app.comicly.upscale

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import androidx.core.content.edit
import app.comicly.BuildConfig
import app.comicly.core.UpscaleModel
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

internal enum class ProbeKind { ANIME4K, GPU, CPU, OVERHEAD }

/** Tries what this device can do. */
internal interface Prober {
    suspend fun probe(kind: ProbeKind): ProbeResult

    /** No more probes for now. */
    fun done() {}
}

/** Runs all probes that are needed: the CPU only when the GPU isn't fast enough (decision 29). */
internal suspend fun Prober.probeDevice(): UpscaleProbe = try {
    val anime4k = probe(ProbeKind.ANIME4K)
    val overhead = probe(ProbeKind.OVERHEAD).ms ?: 0.0
    // A software renderer is no GPU: animevideov3 on it would only be a slower CPU.
    val software = anime4k.problem == ProbeProblem.NO_GPU || anime4k.name?.let(Anime4K::isSoftware) == true
    val gpu = if (software) ProbeResult(problem = ProbeProblem.NO_GPU) else probe(ProbeKind.GPU)
    val soFar = UpscaleProbe(gpu = gpu, anime4k = anime4k, overheadMs = overhead)
    val gpuPageMs = UpscaleStatus(soFar).pageMs(UpscaleModel.ANIME_VIDEO_V3)
    if (UpscaleChoice.needsCpuProbe(gpuPageMs)) soFar.copy(cpu = probe(ProbeKind.CPU)) else soFar
} finally {
    done()
}

/** The probes themselves: a drawn tile through the real engine, checked and timed. */
internal object ProbeRunner {
    fun run(context: Context, kind: ProbeKind): ProbeResult = try {
        when (kind) {
            ProbeKind.ANIME4K -> anime4k(context)
            ProbeKind.GPU -> video(context, UpscaleDevice.GPU)
            ProbeKind.CPU -> video(context, UpscaleDevice.CPU)
            ProbeKind.OVERHEAD -> overhead()
        }
    } catch (e: Exception) {
        Log.i(TAG, "$kind can't run here", e)
        ProbeResult(problem = ProbeProblem.CANT_RUN)
    } catch (e: LinkageError) {
        Log.i(TAG, "$kind can't run here", e)
        ProbeResult(problem = ProbeProblem.CANT_RUN)
    } catch (e: OutOfMemoryError) {
        ProbeResult(problem = ProbeProblem.CANT_RUN)
    }

    private fun anime4k(context: Context): ProbeResult = Anime4K.open(context.assets).use { engine ->
        val usable = BuildConfig.DEV_TOOLS || !Anime4K.isSoftware(engine.deviceName)
        val result = if (usable) time(engine, TestPage(Anime4K.TILE)) else ProbeResult(problem = ProbeProblem.NO_GPU)
        result.copy(name = engine.deviceName)
    }

    private fun video(context: Context, device: UpscaleDevice): ProbeResult =
        AnimeVideo { LiteRtModel.open(context, it, device) }.use { time(it, TestPage(AnimeVideo.TILE)) }

    /** A first run that also checks the picture, then up to three timed ones within a few seconds. */
    private fun time(engine: PageEngine, page: TestPage): ProbeResult {
        val check = PictureCheck(page)
        engine.run(page, 2, check) {}
        if (!check.looksRight()) return ProbeResult(problem = ProbeProblem.WRONG_PICTURE)
        val start = SystemClock.elapsedRealtimeNanos()
        var runs = 0
        do {
            engine.run(page, 2, { _, _ -> }) {}
            runs++
        } while (runs < 3 && since(start) < 2_000)
        return ProbeResult(ms = since(start) / runs)
    }

    /** The reference page through everything but the model; the best of two runs after a warm-up. */
    private fun overhead(): ProbeResult {
        val page = TestPage(UpscaleChoice.REFERENCE_WIDTH, UpscaleChoice.REFERENCE_HEIGHT)
        val png = PngWriter(page.width, page.height).apply {
            val all = IntArray(page.width * page.height)
            page.read(all, 0, 0, page.width, page.height)
            add(all, page.height)
        }.finish()
        val nothing = object : TileModel {
            override fun run(input: FloatArray, output: FloatArray) {
                // Lines like a page's, so the PNG has something to compress.
                if (output[0] == 0f) for (i in output.indices) output[i] = if (i / 3 % 37 < 2) 0.1f else 0.9f
            }
            override fun close() = Unit
        }
        val times = List(3) {
            val start = SystemClock.elapsedRealtimeNanos()
            PageImage.enlarge(png, AnimeVideo { nothing }, 2) {}
            since(start)
        }
        return ProbeResult(ms = times.drop(1).min())
    }

    private fun since(nanos: Long) = (SystemClock.elapsedRealtimeNanos() - nanos) / 1e6

    private const val TAG = "Upscale"
}

/** Line art, dots and colour, worked out from the position. */
internal class TestPage(override val width: Int, override val height: Int = width) : PixelSource {
    override fun read(into: IntArray, left: Int, top: Int, width: Int, height: Int) {
        for (y in 0 until height) for (x in 0 until width) into[y * width + x] = at(left + x, top + y)
    }

    private fun at(x: Int, y: Int): Int = when {
        (x + y) % 61 < 3 || x % 83 < 2 -> argb(20, 20, 24)
        y % 128 > 96 -> argb(200 - x % 128, 60 + x % 128, 210)
        x % 128 > 90 && x % 5 < 2 && y % 5 < 2 -> argb(80, 80, 80)
        else -> argb(238, 236, 230)
    }
}

/** Compares a 2× result with its page: averaged back down they are nearly the same, unless a driver got it wrong. */
internal class PictureCheck(private val page: PixelSource) : RowSink {
    private var row = 0
    private var difference = 0L

    override fun add(argb: IntArray, rows: Int) {
        val source = IntArray(page.width * (rows / 2))
        page.read(source, 0, row, page.width, rows / 2)
        for (y in 0 until rows / 2) for (x in 0 until page.width) {
            val s = source[y * page.width + x]
            val i = y * 2 * page.width * 2 + x * 2
            for (shift in intArrayOf(16, 8, 0)) {
                fun c(argb: Int) = (argb ushr shift) and 255
                val mean = (c(argb[i]) + c(argb[i + 1]) + c(argb[i + 2 * page.width]) + c(argb[i + 2 * page.width + 1])) / 4
                difference += abs(mean - c(s))
            }
        }
        row += rows / 2
    }

    /** The models stay within 7 levels of 255; swapped colours, a shift or a black picture are far beyond. */
    fun looksRight(): Boolean = row == page.height && difference < LIMIT * 3 * page.width * page.height

    private companion object {
        const val LIMIT = 12L
    }
}

/**
 * Tries the engines in a process of its own: a graphics driver that fails hard ends that process,
 * not Comicly.
 */
class UpscaleProbeService : Service() {
    private val thread = HandlerThread("upscale-probe")

    override fun onBind(intent: Intent?): IBinder {
        thread.start()
        return Messenger(
            Handler(thread.looper) { message ->
                val kind = ProbeKind.entries[message.what]
                val replyTo = message.replyTo
                val result = ProbeRunner.run(this, kind)
                val reply = Message.obtain(null, message.what)
                reply.data = Bundle().apply {
                    result.ms?.let { putDouble("ms", it) }
                    putString("problem", result.problem?.name)
                    putString("name", result.name)
                }
                try {
                    replyTo.send(reply)
                } catch (_: RemoteException) {
                    // Comicly was closed meanwhile.
                }
                true
            },
        ).binder
    }

    override fun onDestroy() {
        // Gives the GPU's memory back at once.
        Process.killProcess(Process.myPid())
    }
}

/** Asks [UpscaleProbeService], in a new process after one was lost. */
internal class ServiceProber(private val context: Context) : Prober {
    private class Connection : ServiceConnection {
        val binder = CompletableDeferred<IBinder>()
        val lost = CompletableDeferred<Unit>()

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            binder.complete(service)
        }

        override fun onServiceDisconnected(name: ComponentName) {
            lost.complete(Unit)
        }

        override fun onBindingDied(name: ComponentName) {
            lost.complete(Unit)
        }
    }

    private var connection: Connection? = null

    override suspend fun probe(kind: ProbeKind): ProbeResult {
        val current = connection ?: Connection().also {
            connection = it
            if (!context.bindService(Intent(context, UpscaleProbeService::class.java), it, Context.BIND_AUTO_CREATE)) it.lost.complete(Unit)
        }
        val result = withTimeoutOrNull(TIMEOUT_MS) { ask(current, kind) } ?: ProbeResult(problem = ProbeProblem.TIMED_OUT)
        // A stuck or lost process can't answer the next question.
        if (result.problem == ProbeProblem.TIMED_OUT || result.problem == ProbeProblem.CRASHED) done()
        return result
    }

    private suspend fun ask(connection: Connection, kind: ProbeKind): ProbeResult {
        val crashed = ProbeResult(problem = ProbeProblem.CRASHED)
        val binder = select<IBinder?> {
            connection.binder.onAwait { it }
            connection.lost.onAwait { null }
        } ?: return crashed
        val answer = CompletableDeferred<ProbeResult>()
        val receiver = Messenger(
            Handler(Looper.getMainLooper()) { message ->
                val data = message.data
                answer.complete(
                    ProbeResult(
                        ms = if (data.containsKey("ms")) data.getDouble("ms") else null,
                        problem = data.getString("problem")?.let(ProbeProblem::valueOf),
                        name = data.getString("name"),
                    ),
                )
                true
            },
        )
        try {
            Messenger(binder).send(Message.obtain(null, kind.ordinal).apply { replyTo = receiver })
        } catch (_: RemoteException) {
            return crashed
        }
        return select {
            answer.onAwait { it }
            connection.lost.onAwait { crashed }
        }
    }

    override fun done() {
        connection?.let(context::unbindService)
        connection = null
    }

    private companion object {
        const val TIMEOUT_MS = 90_000L
    }
}

/** Keeps the probe's result until Comicly or the system is updated. */
internal interface ProbeStore {
    fun read(): UpscaleProbe?
    fun write(probe: UpscaleProbe)
}

internal class PrefsProbeStore(context: Context) : ProbeStore {
    private val prefs = context.getSharedPreferences("upscale_probe", Context.MODE_PRIVATE)
    private val version = "${BuildConfig.VERSION_CODE}|${Build.FINGERPRINT}"

    override fun read(): UpscaleProbe? {
        if (prefs.getString("version", null) != version) return null
        return runCatching {
            val json = JSONObject(prefs.getString("probe", null) ?: return null)
            fun result(name: String) = json.optJSONObject(name)?.let {
                ProbeResult(
                    ms = if (it.has("ms")) it.getDouble("ms") else null,
                    problem = if (it.has("problem")) ProbeProblem.valueOf(it.getString("problem")) else null,
                    name = if (it.has("name")) it.getString("name") else null,
                )
            }
            UpscaleProbe(result("gpu"), result("cpu"), result("anime4k"), json.getDouble("overhead"), json.optInt("tries", 1))
        }.getOrNull()
    }

    override fun write(probe: UpscaleProbe) {
        fun json(result: ProbeResult?) = result?.let { JSONObject().putOpt("ms", it.ms).putOpt("problem", it.problem?.name).putOpt("name", it.name) }
        val json = JSONObject().putOpt("gpu", json(probe.gpu)).putOpt("cpu", json(probe.cpu)).putOpt("anime4k", json(probe.anime4k))
            .put("overhead", probe.overheadMs).put("tries", probe.tries)
        prefs.edit { putString("version", version).putString("probe", json.toString()) }
    }
}
