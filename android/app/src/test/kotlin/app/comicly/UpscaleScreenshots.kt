package app.comicly

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.OnboardingStep
import app.comicly.core.Theme
import app.comicly.core.TitleReadingMode
import app.comicly.core.TitleUpscale
import app.comicly.core.UpscaleModel
import app.comicly.ui.ComiclyApp
import app.comicly.ui.ReaderRequest
import app.comicly.ui.onboarding.OnboardingScreen
import app.comicly.ui.onboarding.OnboardingUiState
import app.comicly.ui.reader.LocalPageFiles
import app.comicly.ui.reader.ReaderScreen
import app.comicly.ui.title.ChapterRow
import app.comicly.ui.title.TitleActions
import app.comicly.ui.title.TitlePage
import app.comicly.ui.title.TitleUiState
import app.comicly.ui.upscale.LocalUpscaler
import app.comicly.ui.upscale.UpscaleOffer
import app.comicly.ui.upscale.UpscalingSettingsPage
import app.comicly.upscale.Upscaler
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val WARNING = "Upscaling is slow on this phone: about 9.6 s a page."

abstract class UpscaleShots : TitleShots() {
    private fun settings(upscaler: Upscaler, theme: Theme = Theme.DARK, black: Boolean = false) = show(theme, black) {
        CompositionLocalProvider(LocalUpscaler provides upscaler) { UpscalingSettingsPage(onBack = {}) }
    }

    protected fun t5(name: String, upscaler: Upscaler, theme: Theme = Theme.DARK, black: Boolean = false, to: String? = null) {
        settings(upscaler, theme, black)
        if (to != null) compose.onNodeWithText(to).performScrollTo()
        shot(name)
    }

    protected fun modelMenu(name: String) {
        settings(tested(cpuOnly))
        compose.onNodeWithContentDescription("Model, animevideov3", substring = true).performClick()
        shotWindows(name)
    }

    protected fun onboarding(name: String, upscaler: Upscaler, theme: Theme = Theme.DARK) {
        val state = OnboardingUiState(loading = false, steps = listOf(OnboardingStep.SOURCES, OnboardingStep.UPSCALING), index = 1)
        show(theme) {
            CompositionLocalProvider(LocalUpscaler provides upscaler) { OnboardingScreen(state, {}, {}, {}) }
        }
        shot(name)
    }

    private fun has(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    private fun reader(upscaler: Upscaler, on: Boolean, theme: Theme) {
        lateinit var key: String
        show(theme, setup = { core ->
            key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
            core.mangaWithChapters(DEMO, key)
            core.recordOpened(DEMO, key)
            core.call { setTitleReadingMode(DEMO, key, TitleReadingMode.RIGHT_TO_LEFT) }
            core.call { setTitleUpscale(DEMO, key, TitleUpscale(on, UpscaleModel.ANIME_VIDEO_V3, 2u)) }
        }) {
            CompositionLocalProvider(LocalPageFiles provides testPages(FakePages { 800 to 1200 }), LocalUpscaler provides upscaler) {
                Surface(Modifier.fillMaxSize()) { ReaderScreen(ReaderRequest(DEMO, key, null, null), onClose = {}) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodes(hasContentDescription("Page 1")).fetchSemanticsNodes().isNotEmpty() }
    }

    protected fun r3(name: String, upscaler: Upscaler, on: Boolean = true, theme: Theme = Theme.DARK) {
        reader(upscaler, on, theme)
        compose.onNodeWithContentDescription("Reader settings").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Scale").performScrollTo()
        shotWindows(name)
    }

    /** The page menu with Compare, and Compare itself. */
    protected fun r8(menu: String?, name: String) {
        val engines = FakeEngines(red = 0.6f)
        reader(fakeUpscaler(engines).also { kotlinx.coroutines.runBlocking { it.ensureProbed() } }, on = true, Theme.DARK)
        compose.waitUntil(20_000) {
            Thread.sleep(50)
            if (!has("Compare")) {
                if (has("Save")) {
                    compose.onNode(androidx.compose.ui.test.SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.Dismiss))
                        .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.Dismiss)
                    compose.waitForIdle()
                }
                compose.onNodeWithTag("reader").performTouchInput { longClick(center) }
                compose.waitForIdle()
            }
            has("Compare")
        }
        if (menu != null) shotWindows(menu)
        compose.onNodeWithText("Compare").performClick()
        repeat(5) {
            Thread.sleep(100)
            compose.waitForIdle()
        }
        shot(name)
    }

    private fun titleState(): TitleUiState {
        val rows = (6 downTo 1).map { n ->
            val chapter = app.comicly.core.Chapter(key = "$n", number = n.toFloat(), title = null, volume = null, dateUploaded = null, scanlators = emptyList(), lang = "en", url = null, thumbnail = null, locked = false)
            ChapterRow(chapter, downloaded = n < 3, upscaledScale = if (n == 1) 2 else 0)
        }
        return TitleUiState(sourceId = DEMO, loading = false, title = "Ashen Crown", rows = rows, titleId = 1)
    }

    protected fun selection(name: String, warning: String?, theme: Theme = Theme.DARK) {
        val state = titleState().copy(selected = setOf("5", "4", "2"))
        show(theme) { TitlePage(state, false, TitleActions(), UpscaleOffer(2, warning)) }
        shot(name)
    }

    protected fun titleMenu(name: String, warning: String? = WARNING) {
        val state = titleState()
        show { TitlePage(state, false, TitleActions(), UpscaleOffer(2, warning)) }
        compose.onNodeWithTag("title_menu").performClick()
        shotWindows(name)
    }

    protected fun librarySelection(name: String) {
        var title = ""
        val upscaler = tested(slowGpu)
        show(setup = { core ->
            stock(core, 3)
            title = core.library(null).first().name
        }) {
            CompositionLocalProvider(LocalUpscaler provides upscaler) { ComiclyApp() }
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasContentDescription(title, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasContentDescription(title, substring = true)).performTouchInput { longClick() }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.waitUntil(5_000) {
            Thread.sleep(20)
            compose.onAllNodes(hasText("Download unread upscaled", substring = true)).fetchSemanticsNodes().isNotEmpty()
        }
        shotWindows(name)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class UpscalePhoneScreenshots : UpscaleShots() {
    @Test fun fast() = t5("phone_T5_dark", tested(fastDevice))
    @Test fun fastEnd() = t5("phone_T5_end_dark", tested(fastDevice), to = "Clear upscale cache")
    @Test fun slow() = t5("phone_T5_slow_light", tested(slowGpu), Theme.LIGHT)
    @Test fun slowEnd() = t5("phone_T5_slow_end_light", tested(slowGpu), Theme.LIGHT, to = "Clear upscale cache")
    @Test fun cpu() = t5("phone_T5_cpu_black", tested(cpuOnly), black = true)
    @Test fun nothing() = t5("phone_T5_nothing_dark", tested(nothingRuns))
    @Test fun probing() = t5("phone_T5_probing_dark", testingUpscaler())
    @Test fun large() {
        RuntimeEnvironment.setFontScale(1.5f)
        t5("phone_T5_large", tested(cpuOnly))
    }
    @Test fun models() = modelMenu("phone_T5_models")
    @Test fun setup() = onboarding("phone_O6_dark", tested(fastDevice))
    @Test fun setupSlow() = onboarding("phone_O6_slow_light", tested(cpuOnly), Theme.LIGHT)
    @Test fun setupProbing() = onboarding("phone_O6_probing", testingUpscaler())
    @Test fun setupNothing() = onboarding("phone_O6_nothing", tested(nothingRuns))
    @Test fun setupLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        onboarding("phone_O6_large", tested(cpuOnly))
    }
    @Test fun readerSheet() = r3("phone_R3_upscale_dark", tested(slowGpu))
    @Test fun readerSheetOff() = r3("phone_R3_upscale_off_light", tested(fastDevice), on = false, theme = Theme.LIGHT)
    @Test fun compare() = r8("phone_R7_compare_menu", "phone_R8_dark")
    @Test fun selection() = selection("phone_M4_upscale_dark", null)
    @Test fun selectionSlow() = selection("phone_M4_upscale_slow_light", WARNING, Theme.LIGHT)
    @Test fun selectionLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        selection("phone_M4_upscale_large", WARNING)
    }
    @Test fun menu() = titleMenu("phone_M3_upscale")
    @Test fun library() = librarySelection("phone_L5_upscale")
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class UpscaleTabletScreenshots : UpscaleShots() {
    @Test fun slow() = t5("tablet_T5_slow_dark", tested(cpuOnly))
    @Test fun setup() = onboarding("tablet_O6_dark", tested(cpuOnly))
    @Test fun readerSheet() = r3("tablet_R3_upscale", tested(fastDevice))
    @Test fun compare() = r8(null, "tablet_R8")
}
