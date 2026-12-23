package app.comicly.upscale

import kotlin.math.ceil

/** Where animevideov3 runs on this device (decisions 28 and 29; Android has no NPU path yet). */
enum class UpscaleDevice { GPU, CPU }

/** Which device runs animevideov3, from estimates for a whole reference page. Null means it can't run there. */
object UpscaleChoice {
    /** The limit for a [REFERENCE_WIDTH]×[REFERENCE_HEIGHT] page at 2× (decision 31). */
    const val PAGE_BUDGET_MS = 600.0

    const val REFERENCE_WIDTH = 1200
    const val REFERENCE_HEIGHT = 1700

    fun within(pageMs: Double?): Boolean = pageMs != null && pageMs <= PAGE_BUDGET_MS

    /** The CPU is only tried when the GPU isn't within the limit. */
    fun needsCpuProbe(gpuPageMs: Double?): Boolean = !within(gpuPageMs)

    /** The GPU within the limit; else the faster of the two, slow or not. A tie goes to the GPU. */
    fun choose(gpuPageMs: Double?, cpuPageMs: Double?): UpscaleDevice? = when {
        gpuPageMs == null -> if (cpuPageMs == null) null else UpscaleDevice.CPU
        within(gpuPageMs) || cpuPageMs == null || gpuPageMs <= cpuPageMs -> UpscaleDevice.GPU
        else -> UpscaleDevice.CPU
    }

    /** Model runs for the reference page, for tiles whose cores are [step] px wide with [overlap] px around them. */
    fun referenceTiles(step: Int, overlap: Int): Int = tiles(REFERENCE_WIDTH, step, overlap) * tiles(REFERENCE_HEIGHT, step, overlap)

    private fun tiles(side: Int, step: Int, overlap: Int): Int =
        if (side <= step + 2 * overlap) 1 else ceil(side.toDouble() / step).toInt()
}
