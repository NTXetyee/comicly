package app.comicly

import app.comicly.upscale.AnimeVideo
import app.comicly.upscale.Engines
import app.comicly.upscale.PageEngine
import app.comicly.upscale.PixelSource
import app.comicly.upscale.ProbeKind
import app.comicly.upscale.ProbeResult
import app.comicly.upscale.ProbeStore
import app.comicly.upscale.Prober
import app.comicly.upscale.RowSink
import app.comicly.upscale.TileModel
import app.comicly.upscale.UpscaleDevice
import app.comicly.upscale.UpscaleProbe
import app.comicly.upscale.Upscaler

/** Repeats every pixel [scale] times, so a page's right result is known exactly. */
internal class RepeatModel(private val scale: Int, private val red: Float = 1f, private val ran: () -> Unit = {}) : TileModel {
    override fun run(input: FloatArray, output: FloatArray) {
        ran()
        val side = AnimeVideo.TILE
        for (y in 0 until side * scale) for (x in 0 until side * scale) for (c in 0..2) {
            output[(y * side * scale + x) * 3 + c] = input[(y / scale * side + x / scale) * 3 + c] * if (c == 0) red else 1f
        }
    }
    override fun close() = Unit
}

internal class Kept(var probe: UpscaleProbe?) : ProbeStore {
    override fun read() = probe
    override fun write(probe: UpscaleProbe) {
        this.probe = probe
    }
}

internal class NoProbes : Prober {
    override suspend fun probe(kind: ProbeKind): ProbeResult = error("Not asked for")
}

internal class FakeEngines(private val red: Float = 1f, val beforeTile: () -> Unit = {}) : Engines {
    val opened = mutableListOf<String>()
    var closed = 0
    var fail = false

    private fun engine(name: String): PageEngine {
        opened += name
        val inner = AnimeVideo { RepeatModel(it, red, beforeTile) }
        return object : PageEngine {
            override fun run(page: PixelSource, scale: Int, sink: RowSink, step: () -> Unit) {
                if (fail) error("GPU lost")
                inner.run(page, scale, sink, step)
            }
            override fun close() {
                closed++
            }
        }
    }

    override fun animeVideo(device: UpscaleDevice) = engine("video on $device")
    override fun anime4k() = engine("anime4k")
}

/** A device with a fast GPU. */
internal val fastDevice = UpscaleProbe(gpu = ProbeResult(5.0), anime4k = ProbeResult(5.0, name = "Test GPU"))

/** An upscaler that repeats pixels, on a device that was tested with the result [probe]. */
internal fun fakeUpscaler(engines: Engines = FakeEngines(), probe: UpscaleProbe = fastDevice, idleMs: Long = 60_000) =
    Upscaler(NoProbes(), Kept(probe), engines, idleMs = idleMs)
