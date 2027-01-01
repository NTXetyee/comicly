package app.comicly.upscale

import app.comicly.core.UpscaleModel

/** Why something can't upscale on this device. */
enum class ProbeProblem {
    /** No GPU, or only a software one. */
    NO_GPU,

    /** The GPU or its driver can't run it. */
    CANT_RUN,

    /** The driver ended the test's process. */
    CRASHED,
    TIMED_OUT,

    /** It ran, but the picture came out wrong. */
    WRONG_PICTURE,
}

/** One thing that was tried: [ms] for one tile, or why it can't run. */
data class ProbeResult(val ms: Double? = null, val problem: ProbeProblem? = null, val name: String? = null)

/** What this device can do, measured once per app and system version. Null means it wasn't tried. */
data class UpscaleProbe(
    /** animevideov3 on the GPU, a 256 px tile. */
    val gpu: ProbeResult? = null,
    /** animevideov3 on the CPU; only tried when the GPU isn't fast enough. */
    val cpu: ProbeResult? = null,
    /** Anime4K, a 512 px tile. */
    val anime4k: ProbeResult? = null,
    /** What the reference page costs besides animevideov3: decoding, cutting and joining tiles, the PNG. */
    val overheadMs: Double = 0.0,
    /** How many times the device was tested. */
    val tries: Int = 1,
) {
    val gpuName: String? get() = anime4k?.name

    /** A test was lost or took too long, which also happens when the system was busy or short of memory. */
    val unlucky: Boolean
        get() = listOf(gpu, cpu, anime4k).any { it?.problem == ProbeProblem.CRASHED || it?.problem == ProbeProblem.TIMED_OUT }
}

/** That upscaling is slow here: about [pageMs] for a page. [noGpu]: because no GPU can do it. */
data class Slow(val pageMs: Double, val noGpu: Boolean)

/** What can upscale now, and how fast (port of the Windows Upscaler's state). */
data class UpscaleStatus(
    /** Null until this device was tested. */
    val probe: UpscaleProbe? = null,
    val probing: Boolean = false,
    /** Too many pages failed: upscaling is off until the app restarts. */
    val stopped: Boolean = false,
    /** Test builds let Anime4K run slower than the limit, so it can be seen on an emulator. */
    val testing: Boolean = false,
) {
    private fun pageMs(result: ProbeResult?): Double? = result?.ms?.let { it * VIDEO_TILES + (probe?.overheadMs ?: 0.0) }

    /** Where animevideov3 runs, or null when it can't. */
    val device: UpscaleDevice? get() = UpscaleChoice.choose(pageMs(probe?.gpu), pageMs(probe?.cpu))

    /** About how long a page takes with [model] (1200×1700 at 2×), or null when it can't run. */
    fun pageMs(model: UpscaleModel): Double? = when (model) {
        UpscaleModel.ANIME4_K -> probe?.anime4k?.ms?.let { it * ANIME4K_TILES }
        UpscaleModel.ANIME_VIDEO_V3 -> when (device) {
            UpscaleDevice.GPU -> pageMs(probe?.gpu)
            UpscaleDevice.CPU -> pageMs(probe?.cpu)
            null -> null
        }
    }

    /** Anime4K works, but over the limit: it can't be picked. */
    val anime4kTooSlow: Boolean get() = !testing && pageMs(UpscaleModel.ANIME4_K)?.let { !UpscaleChoice.within(it) } == true

    fun isAvailable(model: UpscaleModel): Boolean = !stopped && when (model) {
        UpscaleModel.ANIME4_K -> pageMs(model) != null && !anime4kTooSlow
        UpscaleModel.ANIME_VIDEO_V3 -> device != null
    }

    /** Some model can run: menus offer "Download upscaled", the reader its switch. */
    val available: Boolean get() = UpscaleModel.entries.any(::isAvailable)

    /** The model that runs for a choice: the chosen one, else the other if only that can run here. */
    fun resolve(model: UpscaleModel): UpscaleModel? =
        if (isAvailable(model)) model else UpscaleModel.entries.firstOrNull(::isAvailable)

    /** The warning where upscaling is turned on (decisions 28 and 29); null within the limit. */
    fun slow(model: UpscaleModel): Slow? {
        if (resolve(model) != UpscaleModel.ANIME_VIDEO_V3) return null
        val ms = pageMs(UpscaleModel.ANIME_VIDEO_V3)?.takeIf { !UpscaleChoice.within(it) } ?: return null
        return Slow(ms, noGpu = device == UpscaleDevice.CPU && probe?.gpu?.ms == null)
    }

    private companion object {
        val VIDEO_TILES = UpscaleChoice.referenceTiles(AnimeVideo.STEP, AnimeVideo.OVERLAP)
        val ANIME4K_TILES = UpscaleChoice.referenceTiles(Anime4K.TILE, 0)
    }
}
