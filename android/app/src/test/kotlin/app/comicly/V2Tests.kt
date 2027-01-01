package app.comicly

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.CoreException
import app.comicly.core.Page
import app.comicly.core.Theme
import app.comicly.core.Tracker
import androidx.activity.ComponentActivity
import app.comicly.data.AppLanguage
import app.comicly.data.CoreGateway
import app.comicly.data.PageFetcher
import app.comicly.ui.common.CoreMessages
import app.comicly.ui.common.uiText
import app.comicly.ui.reader.PageLoad
import app.comicly.ui.reader.PageStore
import app.comicly.ui.theme.Accent
import app.comicly.ui.theme.ReadyAccents
import app.comicly.ui.theme.colorSchemeFor
import app.comicly.ui.tracking.TrackingSheetState
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** White paper, 800 by 1200, with a drawing at 120..700 by 150..1000. */
class PaperPages : PageFetcher {
    override suspend fun fetch(url: String, headers: Map<String, String>, into: File) {
        val bitmap = Bitmap.createBitmap(800, 1200, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).apply {
            drawColor(Color.WHITE)
            drawRect(120f, 150f, 700f, 1000f, android.graphics.Paint().apply { color = Color.rgb(90, 60, 130) })
        }
        into.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

class CropBordersTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `a page loses its margins, and gets them back`() = runTest {
        testCore(main.dispatcher)
        val store = PageStore(testPages(PaperPages()), CoroutineScope(Dispatchers.Unconfined), decoding = Dispatchers.Unconfined)
        val sizes = mutableListOf<IntSize>()
        store.onSize = { _, size -> sizes += size }
        store.open(listOf(Page(0u, "https://a/1", null, emptyMap(), null, null), Page(1u, "https://a/2", null, emptyMap(), null, null)))
        store.want(0)
        val whole = IntRect(0, 0, 800, 1200)
        assertEquals(whole, store.part(0))

        store.crop = true
        val part = store.part(0)!!
        // A little of the margin stays, and nothing of the drawing goes.
        assertTrue("$part", part.left in 90..120 && part.top in 120..150 && part.right in 700..730 && part.bottom in 1000..1030)
        store.want(1)
        assertEquals("a page loaded now is cut as well", part, store.part(1))
        assertEquals("spreads go by the whole page", listOf(IntSize(800, 1200), IntSize(800, 1200)), sizes)
        val image = store.image(0) as PageLoad.Ready
        val bitmap = store.decode(0, image, part, 1)!!
        assertEquals(part.size, IntSize(bitmap.width, bitmap.height))

        store.crop = false
        assertEquals(whole, store.part(0))
    }
}

class AccentTest : CoreTest() {
    private fun contrast(a: androidx.compose.ui.graphics.Color, b: androidx.compose.ui.graphics.Color): Float {
        val (x, y) = a.luminance() + 0.05f to b.luminance() + 0.05f
        return maxOf(x, y) / minOf(x, y)
    }

    @Test
    fun `text stays readable with any accent`() {
        testCore()
        val colors = ReadyAccents.filterNotNull() + listOf(0x000000u, 0xFFFFFFu, 0x0000FFu, 0xFFFF00u, 0x808080u, 0x102030u)
        for (rgb in colors) for (dark in listOf(true, false)) for (black in listOf(true, false)) {
            val scheme: ColorScheme = Accent.of(rgb, dark)!!.scheme(colorSchemeFor(dark, black))
            listOf(
                "button" to contrast(scheme.primary, scheme.onPrimary),
                "container" to contrast(scheme.primaryContainer, scheme.onPrimaryContainer),
                "selection" to contrast(scheme.secondaryContainer, scheme.onSecondaryContainer),
                "second line in a selection" to contrast(scheme.secondaryContainer, scheme.onSurfaceVariant) + 0.5f,
            ).forEach { (what, value) -> assertTrue("$what of ${rgb.toString(16)}, dark $dark: $value", value >= 4.4f) }
        }
    }

    @Test
    fun `lime stays as it was`() {
        testCore()
        assertEquals(null, Accent.of(null, true))
        assertEquals(null, Accent.of(0x9FC131u, true))
    }
}

class TurkishTest : CoreTest() {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val turkish = app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag("tr")) }).resources

    @Test
    fun `messages of the core come in Turkish, also inside each other`() {
        assertEquals("Kitsu oturumunu yeniden aç", CoreMessages.translate(turkish, "Sign in to Kitsu again"))
        assertEquals(
            "a.cbz açılamıyor: İçinde resim yok",
            CoreMessages.translate(turkish, "a.cbz can't be opened: There are no pictures in it"),
        )
        assertEquals("Bu yedek bozuk ya da eksik.", CoreException.Backup("This backup is damaged or incomplete.").uiText().resolve(turkish))
        assertEquals("Something new", CoreMessages.translate(turkish, "Something new"))
        assertEquals("Sign in to Kitsu again.", CoreException.Tracker("Sign in to Kitsu again").uiText().resolve(app.resources))
        assertEquals("Cilt 1 Bölüm 12.5", CoreMessages.chapter(turkish, "Vol. 1 Ch. 12.5"))
        assertEquals("Vol. 1 Ch. 12.5", CoreMessages.chapter(app.resources, "Vol. 1 Ch. 12.5"))
    }

    @Test
    fun `every message in the table finds itself, with a dollar sign in it too`() {
        val table = JSONObject(turkish.openRawResource(R.raw.core_messages).bufferedReader().readText())
        table.keys().forEach { english ->
            val message = english.replace(Regex("\\{\\d\\}"), "C:\\\\x \\$1")
            assertFalse(english, CoreMessages.translate(turkish, message) == message)
        }
    }
}

/** Before Android 13 Comicly keeps the language itself. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [30], application = Application::class)
class OldAndroidLanguageTest {
    @Test
    fun `a picked language counts for screens and notifications, and System goes back to the phone's`() {
        val before = Locale.getDefault()
        try {
            val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
            assertEquals(null, AppLanguage.picked(activity))
            AppLanguage.pick(activity, "tr")
            assertEquals("tr", AppLanguage.picked(activity))
            assertEquals("Kitaplık", activity.applicationContext.getString(R.string.nav_library))
            // What the activity is given when it is made anew.
            assertEquals("Kitaplık", AppLanguage.wrap(activity.applicationContext).getString(R.string.nav_library))
            AppLanguage.pick(activity, null)
            assertEquals(null, AppLanguage.picked(activity))
            assertEquals("Library", activity.applicationContext.getString(R.string.nav_library))
        } finally {
            Locale.setDefault(before)
        }
    }
}

class MangaBakaTest : CoreTest() {
    @Test
    fun `it can be the preferred tracker, with scores out of 100`() = runBlocking {
        assertTrue(Tracker.MANGA_BAKA in testCore().call { preferredTrackerChoices() })
        assertEquals(100, TrackingSheetState(preferred = Tracker.MANGA_BAKA).scoreMax)
        assertEquals(10, TrackingSheetState(preferred = Tracker.KITSU).scoreMax)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class V2Screenshots : ScreenshotBase() {
    private suspend fun fill(core: CoreGateway) {
        val reading = core.folders().first { it.name == "Reading" }.id
        listOf(DEMO, DEMO_JA).forEach { source ->
            runCatching { core.installSource(source) }
            core.browse(source, null, null, emptyList(), 1).items.take(6).forEach { core.addToLibrary(source, it.key, listOf(reading)) }
        }
    }

    private fun appearance() {
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_appearance").performClick()
    }

    @Test fun languages() {
        launch(setup = ::fill)
        assertTrue(compose.onAllNodes(hasContentDescription("English", substring = true)).fetchSemanticsNodes().isNotEmpty())
        shot("phone_L1_languages")
    }

    @Test fun languagesInTheList() {
        launch(Theme.LIGHT, setup = { fill(it); it.setSettings(it.settings().copy(libraryListView = true)) })
        shot("phone_L2_languages_light")
    }

    @Test fun accentDark() {
        launch(setup = ::fill, accent = 0x8B6CF0u)
        shot("phone_L1_violet")
        appearance()
        shot("phone_T2_violet")
    }

    @Test fun accentLight() {
        launch(Theme.LIGHT, setup = ::fill, accent = 0xE5484Du)
        shot("phone_L1_red_light")
        appearance()
        shot("phone_T2_red_light")
    }

    @Test fun ownColor() {
        val core = launch(accent = 0x3E8EF7u)
        appearance()
        compose.onNodeWithTag("accent_2").assertIsSelected()
        compose.onNodeWithTag("accent_own").performClick()
        shotTop("phone_T2_own_color")
        compose.onNodeWithTag("accent_use").performClick()
        compose.waitForIdle()
        // Used as it was: that is the ready blue.
        runBlocking { assertEquals(0x3E8EF7u, core.settings().accentColor) }
        compose.onNodeWithTag("accent_5").performClick()
        compose.waitForIdle()
        runBlocking { assertEquals(0xE5484Du, core.settings().accentColor) }
        compose.onNodeWithTag("accent_0").performClick()
        compose.waitForIdle()
        runBlocking { assertEquals(null, core.settings().accentColor) }
    }

    @Test
    @Config(qualifiers = "+tr")
    fun turkish() {
        launch(setup = ::fill)
        // The tracker's folders too.
        compose.onNodeWithText("Okunacak").assertIsDisplayed()
        shot("phone_L1_tr")
        compose.onNodeWithTag("nav_Settings").performClick()
        shot("phone_T1_tr")
        compose.onNodeWithTag("settings_appearance").performClick()
        shot("phone_T2_tr")
    }

    @Test
    @Config(qualifiers = "+tr")
    fun turkishReaderSettings() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithText("Okuyucu").performScrollTo().performClick()
        shot("phone_T4_tr_light")
    }
}
