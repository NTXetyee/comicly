package app.comicly

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.comicly.core.Theme
import app.comicly.data.OnboardingStep
import app.comicly.ui.onboarding.OnboardingScreen
import app.comicly.ui.onboarding.OnboardingUiState
import app.comicly.ui.ComiclyApp
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.theme.ComiclyTheme
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the M0 screens to app/build/screenshots so they can be compared with the mockups
 * (design screens L12, T1, T2, T3, T12) in dark, light and true black.
 */
abstract class ScreenshotBase {
    @get:Rule val compose = createComposeRule()

    protected fun launch(theme: Theme = Theme.DARK, trueBlack: Boolean = false) {
        val core = FakeCoreGateway()
        runBlocking { core.createFolder("Weekend") }
        compose.setContent {
            ComiclyTheme(theme = theme, trueBlack = trueBlack) {
                CompositionLocalProvider(LocalCoreGateway provides core) { ComiclyApp() }
            }
        }
        compose.waitForIdle()
    }

    protected fun shot(name: String) {
        compose.waitForIdle()
        val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class PhoneScreenshots : ScreenshotBase() {
    @Test fun libraryDark() { launch(); shot("phone_L12_dark") }
    @Test fun libraryLight() { launch(Theme.LIGHT); shot("phone_L12_light") }
    @Test fun libraryBlack() { launch(trueBlack = true); shot("phone_L12_black") }

    @Test fun settingsRoot() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Settings").performClick()
        shot("phone_T1_light")
    }

    @Test fun appearance() {
        launch()
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_appearance").performClick()
        shot("phone_T2_dark")
    }

    @Test fun folders() {
        launch(trueBlack = true)
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_library").performClick()
        shot("phone_T3_black")
        compose.onNodeWithText("Edit folders").performClick()
        shot("phone_T3_folders_black")
    }

    @Test fun onboarding() {
        val state = OnboardingUiState(loading = false, steps = listOf(OnboardingStep.WELCOME, OnboardingStep.SOURCES))
        compose.setContent {
            ComiclyTheme(theme = Theme.DARK) {
                var s by remember { mutableStateOf(state) }
                OnboardingScreen(s, onNext = { s = s.copy(index = s.index + 1) }, onSkip = {}, onBack = {})
            }
        }
        shot("phone_O1_dark")
        compose.onNodeWithTag("onboarding_next").performClick()
        shot("phone_O4_dark")
    }

    @Test fun about() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_about").performScrollTo().performClick()
        shot("phone_T12_light")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class TabletScreenshots : ScreenshotBase() {
    @Test fun library() { launch(); shot("tablet_L12_dark") }

    @Test fun settings() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Settings").performClick()
        shot("tablet_T1_light")
    }
}
