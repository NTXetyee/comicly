package app.comicly

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.core.graphics.withTranslation
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.ui.ComiclyApp
import app.comicly.ui.LocalAppearance
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.upscale.LocalUpscaler
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.Uri
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.DataSource
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.ImageFetchResult
import coil3.request.Options
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule

/**
 * Base for tests that render screens to app/build/screenshots, to compare with the mockups in dark,
 * light and true black. Images are drawn from their URL, so covers and pages show without a network.
 */
abstract class ScreenshotBase {
    @get:Rule val compose = createComposeRule()

    @OptIn(DelicateCoilApi::class)
    @Before
    fun fakeImages() {
        SingletonImageLoader.setUnsafe { context ->
            // On the test's own thread, so waitForIdle() sees the finished images.
            ImageLoader.Builder(context)
                .components { add(DrawnImages.Factory) }
                .coroutineContext(Dispatchers.Unconfined)
                .build()
        }
    }

    /**
     * Robolectric resolves some file calls on first use, holding its one class loader lock. When that
     * happened on a page-loading thread while the main thread loaded a class, both waited forever.
     */
    @Before
    fun resolveFileCalls() {
        val file = File.createTempFile("warm", ".png").apply { writeBytes(ByteArray(8)) }
        BitmapFactory.decodeFile(file.path)
        file.delete()
    }

    /** The whole app on a fresh in-memory core with the demo source and one custom folder. */
    protected fun launch(
        theme: Theme = Theme.DARK,
        trueBlack: Boolean = false,
        setup: suspend (CoreGateway) -> Unit = {},
        accent: UInt? = null,
    ): CoreGateway = show(theme, trueBlack, setup, accent) { ComiclyApp() }

    /** One screen or sheet with everything it may read from the app around it. */
    protected fun show(
        theme: Theme = Theme.DARK,
        trueBlack: Boolean = false,
        setup: suspend (CoreGateway) -> Unit = {},
        accent: UInt? = null,
        content: @Composable (CoreGateway) -> Unit,
    ): CoreGateway {
        val core = testCore()
        runBlocking {
            core.createFolder("Weekend")
            core.setSettings(core.settings().copy(theme = theme, trueBlack = trueBlack, accentColor = accent))
            setup(core)
        }
        val appearance = AppearanceViewModel(core)
        // Never the real upscaler: its probe service would outlive the test.
        val upscaler = fakeUpscaler(probe = fastDevice)
        compose.setContent {
            ComiclyTheme(theme = theme, trueBlack = trueBlack, accent = accent) {
                CompositionLocalProvider(LocalCoreGateway provides core, LocalAppearance provides appearance, LocalUpscaler provides upscaler) { content(core) }
            }
        }
        compose.waitForIdle()
        return core
    }

    /** Images fade in on the wall clock from their first draw, and only a capture draws here. */
    protected fun capture(node: SemanticsNodeInteraction): Bitmap {
        compose.waitForIdle()
        node.captureToImage()
        Thread.sleep(250)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        return node.captureToImage().asAndroidBitmap()
    }

    protected fun shot(name: String) = save(name, capture(compose.onRoot()))

    /** The topmost window (a sheet, dialog or menu over the app). */
    protected fun shotTop(name: String) {
        compose.waitForIdle()
        // Below them all, the activity. captureToImage() draws that one whichever root it is asked for.
        val image = capture(compose.onAllNodes(isRoot())[0]).let { it.copy(Bitmap.Config.ARGB_8888, true) }
        val canvas = Canvas(image)
        compose.onAllNodes(isRoot()).fetchSemanticsNodes()
            .map { (it.root as ViewRootForTest).view.rootView }
            .filter { ((it.layoutParams as? WindowManager.LayoutParams)?.type ?: 0) != WindowManager.LayoutParams.TYPE_BASE_APPLICATION }
            .forEach { window ->
                val at = IntArray(2).also(window::getLocationOnScreen)
                canvas.drawColor(Color.argb(82, 0, 0, 0))
                canvas.withTranslation(at[0].toFloat(), at[1].toFloat()) { window.draw(this) }
            }
        save(name, image)
    }

    private fun save(name: String, bitmap: Bitmap) {
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Demo titles in the library, opened once each (history). */
    protected suspend fun stock(core: CoreGateway, count: Int = 6): List<Long> =
        core.browse(DEMO, null, null, emptyList(), 1).items.take(count).map {
            core.mangaWithChapters(DEMO, it.key)
            core.recordOpened(DEMO, it.key)
            core.addToLibrary(DEMO, it.key, emptyList())
        }
}

/** Draws a flat image per URL: the size in a `…/800x1200/…` path (2:3 otherwise), a colour from the hash. */
private class DrawnImages(private val url: String) : Fetcher {
    override suspend fun fetch(): FetchResult {
        val size = Regex("/(\\d+)x(\\d+)/").find(url)?.destructured?.let { (w, h) -> w.toInt() to h.toInt() } ?: (300 to 450)
        val bitmap = Bitmap.createBitmap(size.first, size.second, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        if ("white" in url) {
            canvas.drawColor(Color.WHITE)
            return ImageFetchResult(bitmap.asImage(), isSampled = false, dataSource = DataSource.MEMORY)
        }
        val hue = (url.hashCode() and 0xFFFF) % 360f
        canvas.drawColor(Color.HSVToColor(floatArrayOf(hue, 0.35f, 0.45f)))
        val paint = Paint().apply { color = Color.HSVToColor(floatArrayOf(hue, 0.2f, 0.8f)); strokeWidth = 6f; style = Paint.Style.STROKE }
        val inset = 24f
        canvas.drawRect(inset, inset, size.first - inset, size.second * 0.45f, paint)
        canvas.drawRect(inset, size.second * 0.5f, size.first * 0.55f, size.second - inset, paint)
        canvas.drawRect(size.first * 0.6f, size.second * 0.5f, size.first - inset, size.second - inset, paint)
        return ImageFetchResult(bitmap.asImage(), isSampled = false, dataSource = DataSource.MEMORY)
    }

    object Factory : Fetcher.Factory<Uri> {
        override fun create(data: Uri, options: Options, imageLoader: ImageLoader): Fetcher? =
            if (data.scheme == "http" || data.scheme == "https") DrawnImages(data.toString()) else null
    }
}
