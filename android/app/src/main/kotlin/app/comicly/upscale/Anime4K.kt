package app.comicly.upscale

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES31
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Anime4K's mode A as OpenGL ES 3.1 compute shaders, GPU only: Restore (CNN, M), which mends lines and
 * takes out compression noise, then Upscale (CNN x2, M), which alone would keep a page as it is. Pages
 * run in 512 px tiles with 16 px around them, more than both networks look at, so a long page needs no
 * more graphics memory than a short one. One run doubles a page: 4× upscales twice (and restores once),
 * 3× is averaged down from 4×.
 * Belongs to the thread that opened it.
 */
internal class Anime4K private constructor(assets: AssetManager) : PageEngine {
    private class Pass(val program: Int, val save: String, val bind: List<String>)

    private val egl = Egl()
    override val holdsUpDrawing: Boolean get() = !egl.givesWay

    /** The GPU's name, like "Adreno (TM) 740". */
    val deviceName: String

    private val passes: List<Pass>

    /** Upscale alone, for a page that was restored already. */
    private val upscalePasses: List<Pass>
    private val textures = HashMap<String, Int>()
    private val enlarged: Int
    private val framebuffer = IntArray(1)
    private val inPixels = pixels(SIDE * SIDE)
    private val outPixels = pixels(4 * TILE * TILE)

    init {
        try {
            deviceName = GLES31.glGetString(GLES31.GL_RENDERER).orEmpty()
            val version = IntArray(2)
            GLES31.glGetIntegerv(GLES31.GL_MAJOR_VERSION, version, 0)
            GLES31.glGetIntegerv(GLES31.GL_MINOR_VERSION, version, 1)
            if (version[0] * 10 + version[1] < 31) throw UnsupportedOperationException("OpenGL ES ${version[0]}.${version[1]}")

            fun text(name: String) = assets.open("shaders/anime4k/$name").bufferedReader().use { it.readText() }
            passes = text("passes.txt").lines().filter { it.isNotBlank() }.map { line ->
                val (file, save, bind) = line.split('\t')
                Pass(compile(file, text(file)), save, bind.split(' '))
            }
            upscalePasses = passes.drop(passes.indexOfFirst { it.save == RESTORED } + 1)
            // The page's tile has 8 bits a channel, every convolution writes half floats.
            textures[PAGE] = texture(GLES31.GL_RGBA8, SIDE)
            passes.map { it.save }.distinct().filter { it != PAGE }.forEach { textures[it] = texture(GLES31.GL_RGBA16F, SIDE) }
            enlarged = texture(GLES31.GL_RGBA8, 2 * SIDE)
            GLES31.glGenFramebuffers(1, framebuffer, 0)
            GLES31.glBindFramebuffer(GLES31.GL_FRAMEBUFFER, framebuffer[0])
            GLES31.glFramebufferTexture2D(GLES31.GL_FRAMEBUFFER, GLES31.GL_COLOR_ATTACHMENT0, GLES31.GL_TEXTURE_2D, enlarged, 0)
            check(GLES31.glCheckFramebufferStatus(GLES31.GL_FRAMEBUFFER) == GLES31.GL_FRAMEBUFFER_COMPLETE) { "No framebuffer" }
            checkGl("setting up")
        } catch (e: Throwable) {
            egl.close()
            throw e
        }
    }

    override fun run(page: PixelSource, scale: Int, sink: RowSink, step: () -> Unit) {
        if (scale == 2) return twice(page, restore = true, sink, step)
        val half = Bitmap.createBitmap(page.width * 2, page.height * 2, Bitmap.Config.ARGB_8888)
        try {
            half.setHasAlpha(false)
            var y = 0
            twice(page, restore = true, { argb, rows -> half.setPixels(argb, 0, half.width, 0, y, half.width, rows); y += rows }, step)
            val whole = if (scale == 4) sink else RowSink { argb, rows ->
                sink.add(FourToThree.shrink(argb, half.width * 2, rows), rows / 4 * 3)
            }
            twice(BitmapPixels(half), restore = false, whole, step)
        } finally {
            half.recycle()
        }
    }

    private fun twice(page: PixelSource, restore: Boolean, sink: RowSink, step: () -> Unit) {
        val w = page.width
        val h = page.height
        val window = IntArray(SIDE * SIDE)
        val core = IntArray(4 * TILE * TILE)
        val band = IntArray(2 * w * 2 * minOf(TILE, h))
        for (top in 0 until h step TILE) {
            val rows = minOf(TILE, h - top)
            for (left in 0 until w step TILE) {
                step()
                // The tile around this core, inside the page: the shaders repeat the tile's edge,
                // which is the page's edge wherever there's less than PAD around the core.
                val x = maxOf(0, left - PAD)
                val y = maxOf(0, top - PAD)
                val tileW = minOf(w, left + TILE + PAD) - x
                val tileH = minOf(h, top + TILE + PAD) - y
                page.read(window, x, y, tileW, tileH)
                upload(window, tileW, tileH)
                dispatch(tileW, tileH, restore)
                val columns = minOf(TILE, w - left)
                download(core, 2 * (left - x), 2 * (top - y), 2 * columns, 2 * rows)
                for (r in 0 until 2 * rows) {
                    core.copyInto(band, r * 2 * w + 2 * left, r * 2 * columns, (r + 1) * 2 * columns)
                }
            }
            sink.add(band, 2 * rows)
        }
    }

    private fun upload(argb: IntArray, width: Int, height: Int) {
        for (i in 0 until width * height) argb[i] = swapRedBlue(argb[i])
        inPixels.clear()
        inPixels.asIntBuffer().put(argb, 0, width * height)
        GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, textures.getValue(PAGE))
        GLES31.glTexSubImage2D(GLES31.GL_TEXTURE_2D, 0, 0, 0, width, height, GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, inPixels)
    }

    private fun dispatch(width: Int, height: Int, restore: Boolean) {
        for (pass in if (restore) passes else upscalePasses) {
            val last = pass.save == PAGE
            GLES31.glUseProgram(pass.program)
            GLES31.glUniform2i(0, width, height)
            pass.bind.forEachIndexed { unit, name ->
                GLES31.glActiveTexture(GLES31.GL_TEXTURE0 + unit)
                GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, textures.getValue(if (name == RESTORED && !restore) PAGE else name))
            }
            GLES31.glActiveTexture(GLES31.GL_TEXTURE0)
            if (last) {
                GLES31.glBindImageTexture(0, enlarged, 0, false, 0, GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA8)
            } else {
                GLES31.glBindImageTexture(0, textures.getValue(pass.save), 0, false, 0, GLES31.GL_WRITE_ONLY, GLES31.GL_RGBA16F)
            }
            val size = if (last) 2 else 1
            GLES31.glDispatchCompute((size * width + 7) / 8, (size * height + 7) / 8, 1)
            // The next pass (or the read-back) must see what this one wrote.
            GLES31.glMemoryBarrier(GLES31.GL_TEXTURE_FETCH_BARRIER_BIT or GLES31.GL_FRAMEBUFFER_BARRIER_BIT)
        }
    }

    /** Reading back waits for the GPU to finish the tile. */
    private fun download(into: IntArray, left: Int, top: Int, width: Int, height: Int) {
        outPixels.clear()
        GLES31.glReadPixels(left, top, width, height, GLES31.GL_RGBA, GLES31.GL_UNSIGNED_BYTE, outPixels)
        checkGl("running")
        outPixels.asIntBuffer().get(into, 0, width * height)
        for (i in 0 until width * height) into[i] = swapRedBlue(into[i])
    }

    override fun close() = egl.close()

    companion object {
        const val TILE = 512
        const val PAD = 16
        private const val SIDE = TILE + 2 * PAD
        private const val PAGE = "MAIN"
        private const val RESTORED = "RESTORED"

        /** Throws when this device has no GPU that can run compute shaders. */
        fun open(assets: AssetManager) = Anime4K(assets)

        /** Software renderers (emulators, test machines) count as no GPU. */
        fun isSoftware(deviceName: String): Boolean =
            listOf("SwiftShader", "llvmpipe", "softpipe").any { deviceName.contains(it, ignoreCase = true) }

        /** OpenGL's RGBA bytes as an int are ABGR; opaque both ways. */
        private fun swapRedBlue(c: Int): Int =
            (255 shl 24) or ((c and 0xFF) shl 16) or (c and 0xFF00) or ((c ushr 16) and 0xFF)

        private fun pixels(count: Int) = ByteBuffer.allocateDirect(4 * count).order(ByteOrder.LITTLE_ENDIAN)

        private fun texture(format: Int, side: Int): Int {
            val id = IntArray(1)
            GLES31.glGenTextures(1, id, 0)
            GLES31.glBindTexture(GLES31.GL_TEXTURE_2D, id[0])
            GLES31.glTexStorage2D(GLES31.GL_TEXTURE_2D, 1, format, side, side)
            GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MIN_FILTER, GLES31.GL_NEAREST)
            GLES31.glTexParameteri(GLES31.GL_TEXTURE_2D, GLES31.GL_TEXTURE_MAG_FILTER, GLES31.GL_NEAREST)
            return id[0]
        }

        private fun compile(name: String, source: String): Int {
            val ok = IntArray(1)
            val shader = GLES31.glCreateShader(GLES31.GL_COMPUTE_SHADER)
            GLES31.glShaderSource(shader, source)
            GLES31.glCompileShader(shader)
            GLES31.glGetShaderiv(shader, GLES31.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "$name: ${GLES31.glGetShaderInfoLog(shader)}" }
            val program = GLES31.glCreateProgram()
            GLES31.glAttachShader(program, shader)
            GLES31.glLinkProgram(program)
            GLES31.glDeleteShader(shader)
            GLES31.glGetProgramiv(program, GLES31.GL_LINK_STATUS, ok, 0)
            check(ok[0] != 0) { "$name: ${GLES31.glGetProgramInfoLog(program)}" }
            return program
        }

        private fun checkGl(doing: String) {
            val error = GLES31.glGetError()
            check(error == GLES31.GL_NO_ERROR) { "OpenGL error 0x${error.toString(16)} while $doing" }
        }
    }
}

/** An OpenGL ES 3 context without a window, current on this thread. Closing it frees everything made in it. */
private class Egl : AutoCloseable {
    private val display: EGLDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var surface: EGLSurface = EGL14.EGL_NO_SURFACE

    /** The driver lets drawing go first. */
    var givesWay = false
        private set

    init {
        try {
            check(EGL14.eglInitialize(display, IntArray(1), 0, IntArray(1), 0)) { "No display" }
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            val wanted = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_NONE,
            )
            check(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0) { "No OpenGL ES 3" }
            // Drawing goes first, where the driver knows priorities (nearly every phone's does).
            val priority = if ("EGL_IMG_context_priority" in EGL14.eglQueryString(display, EGL14.EGL_EXTENSIONS).orEmpty().split(' ')) {
                intArrayOf(EGL_CONTEXT_PRIORITY_LEVEL_IMG, EGL_CONTEXT_PRIORITY_LOW_IMG)
            } else {
                intArrayOf()
            }
            context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT, intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, *priority, EGL14.EGL_NONE), 0,
            )
            check(context != EGL14.EGL_NO_CONTEXT) { "No OpenGL ES 3 context" }
            if (priority.isNotEmpty()) {
                val level = IntArray(1)
                givesWay = EGL14.eglQueryContext(display, context, EGL_CONTEXT_PRIORITY_LEVEL_IMG, level, 0) && level[0] == EGL_CONTEXT_PRIORITY_LOW_IMG
            }
            surface = EGL14.eglCreatePbufferSurface(display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "The OpenGL context can't be used" }
        } catch (e: Throwable) {
            close()
            throw e
        }
    }

    // The display is the whole app's: it is never terminated here.
    override fun close() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        surface = EGL14.EGL_NO_SURFACE
        context = EGL14.EGL_NO_CONTEXT
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val EGL_OPENGL_ES3_BIT = 0x40
        const val EGL_CONTEXT_PRIORITY_LEVEL_IMG = 0x3100
        const val EGL_CONTEXT_PRIORITY_LOW_IMG = 0x3103
    }
}
