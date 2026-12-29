package app.comicly.upscale

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.google.ai.edge.litert.TensorBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The network: one tile in (RGB, 0–1, row by row), the same tile enlarged out. */
internal interface TileModel : AutoCloseable {
    fun run(input: FloatArray, output: FloatArray)
}

/**
 * animevideov3 (Real-ESRGAN AnimeVideo v3). Pages go through it in 256 px tiles that overlap by
 * 16 px on each side; only a tile's core is kept, so no seams show. The model files have the scale
 * built in (android/tools/onnx_to_litert.py).
 */
internal class AnimeVideo(override val holdsUpDrawing: Boolean = false, private val open: (scale: Int) -> TileModel) : PageEngine {
    private var model: TileModel? = null
    private var modelScale = 0

    override fun run(page: PixelSource, scale: Int, sink: RowSink, step: () -> Unit) {
        val network = modelFor(scale)
        val w = page.width
        val h = page.height
        val window = IntArray(TILE * TILE)
        val input = FloatArray(TILE * TILE * 3)
        val output = FloatArray(TILE * scale * TILE * scale * 3)
        // A side that fits in one tile needs no overlap.
        val stepX = if (w <= TILE) TILE else STEP
        val stepY = if (h <= TILE) TILE else STEP
        val band = IntArray(w * scale * minOf(stepY, h) * scale)
        for (top in 0 until h step stepY) {
            val rows = minOf(stepY, h - top)
            for (left in 0 until w step stepX) {
                step()
                // The tile around this core, kept inside the page; a page smaller than a tile
                // repeats its edge pixels.
                val x = (left - OVERLAP).coerceIn(0, maxOf(0, w - TILE))
                val y = (top - OVERLAP).coerceIn(0, maxOf(0, h - TILE))
                val readW = minOf(TILE, w)
                val readH = minOf(TILE, h)
                page.read(window, x, y, readW, readH)
                toInput(window, readW, readH, input)
                network.run(input, output)
                keepCore(output, scale, left - x, top - y, minOf(stepX, w - left), rows, band, left * scale, w * scale)
            }
            sink.add(band, rows * scale)
        }
    }

    private fun modelFor(scale: Int): TileModel {
        model?.takeIf { modelScale == scale }?.let { return it }
        model?.close()
        model = null
        return open(scale).also { model = it; modelScale = scale }
    }

    override fun close() {
        model?.close()
        model = null
    }

    companion object {
        const val TILE = 256
        const val OVERLAP = 16
        const val STEP = TILE - 2 * OVERLAP

        fun toInput(argb: IntArray, width: Int, height: Int, input: FloatArray) = parallel(TILE) { y ->
            val row = minOf(y, height - 1) * width
            var t = y * TILE * 3
            for (x in 0 until TILE) {
                val c = argb[row + minOf(x, width - 1)]
                input[t++] = ((c ushr 16) and 255) / 255f
                input[t++] = ((c ushr 8) and 255) / 255f
                input[t++] = (c and 255) / 255f
            }
        }

        /** Copies the core at ([left], [top]) of a tile, [width]×[height] page pixels, into its place in the band. */
        private fun keepCore(
            output: FloatArray, scale: Int, left: Int, top: Int, width: Int, height: Int,
            band: IntArray, bandLeft: Int, bandWidth: Int,
        ) = parallel(height * scale) { y ->
            var s = ((top * scale + y) * TILE * scale + left * scale) * 3
            val row = y * bandWidth + bandLeft
            for (x in 0 until width * scale) {
                band[row + x] = argb(toByte(output[s]), toByte(output[s + 1]), toByte(output[s + 2]))
                s += 3
            }
        }
    }
}

/** animevideov3 on LiteRT. */
internal class LiteRtModel private constructor(
    private val environment: Environment,
    private val model: CompiledModel,
    scale: Int,
) : TileModel {
    private val inputs: List<TensorBuffer> = model.createInputBuffers()
    private val outputs: List<TensorBuffer> = model.createOutputBuffers()
    private val inBytes = direct(AnimeVideo.TILE * AnimeVideo.TILE * 3)
    private val outBytes = direct(AnimeVideo.TILE * scale * AnimeVideo.TILE * scale * 3)

    override fun run(input: FloatArray, output: FloatArray) {
        inBytes.clear()
        inBytes.asFloatBuffer().put(input)
        inputs[0].write(inBytes)
        model.run(inputs, outputs)
        outBytes.clear()
        outputs[0].read(outBytes)
        outBytes.clear()
        outBytes.asFloatBuffer().get(output)
    }

    override fun close() {
        (inputs + outputs).forEach { it.close() }
        model.close()
        environment.close()
    }

    companion object {
        private fun direct(floats: Int) = ByteBuffer.allocateDirect(floats * 4).order(ByteOrder.nativeOrder())

        /** Throws when the model can't run on [device]. */
        fun open(context: Context, scale: Int, device: UpscaleDevice): LiteRtModel {
            val options = when (device) {
                // At the usual priority: with GpuOptions.Priority.LOW drawing does go first, but the chip also slows
                // down (81 ms a tile instead of 22 on an Adreno 750, with nothing else to do). See ScreenMotion.
                UpscaleDevice.GPU -> CompiledModel.Options(Accelerator.GPU)
                UpscaleDevice.CPU -> CompiledModel.Options(Accelerator.CPU).apply {
                    // The fast cores; the rest stay free for the reader.
                    cpuOptions = CompiledModel.CpuOptions((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4), null, null)
                }
            }
            val environment = Environment.create(context)
            try {
                val model = CompiledModel.create(context.assets, "models/animevideov3_x$scale.tflite", options, environment)
                try {
                    // LiteRT may quietly take the CPU instead; the GPU test must not time that.
                    check(device == UpscaleDevice.CPU || model.isNonCpuFullyAccelerated()) { "The GPU can't run the whole model" }
                    return LiteRtModel(environment, model, scale)
                } catch (e: Throwable) {
                    model.close()
                    throw e
                }
            } catch (e: Throwable) {
                environment.close()
                throw e
            }
        }
    }
}
