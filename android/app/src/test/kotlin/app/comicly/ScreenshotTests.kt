package app.comicly

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import app.comicly.core.Theme
import app.comicly.core.OnboardingStep
import app.comicly.ui.onboarding.OnboardingScreen
import app.comicly.ui.onboarding.OnboardingUiState
import app.comicly.ui.ComiclyApp
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.upscale.LocalUpscaler
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
        val state = OnboardingUiState(loading = false, steps = OnboardingStep.entries.sortedBy { listOf(OnboardingStep.WELCOME, OnboardingStep.TRACKER, OnboardingStep.SOURCES, OnboardingStep.UPSCALING).indexOf(it) })
        compose.setContent {
            ComiclyTheme(theme = Theme.DARK) {
                CompositionLocalProvider(LocalCoreGateway provides testCore(), LocalUpscaler provides tested(fastDevice)) {
                    var s by remember { mutableStateOf(state) }
                    OnboardingScreen(s, onNext = { s = s.copy(index = s.index + 1) }, onSkip = {}, onBack = {})
                }
            }
        }
        shot("phone_O1_dark")
        listOf("O2", "O4", "O6").forEach {
            compose.onNodeWithTag("onboarding_next").performClick()
            shot("phone_${it}_dark")
        }
    }

    @Test fun libraryGrid() { launch(Theme.DARK, setup = { stock(it) }); shot("phone_L1_dark") }

    @Test fun browse() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Browse").performClick()
        shot("phone_B1_light")
        compose.onNodeWithTag("source_$DEMO").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("The", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_B2_light")
        compose.onAllNodesWithContentDescription("The", substring = true)[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("library_button")).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_M1_light")
    }

    @Test fun history() {
        launch(trueBlack = true, setup = { stock(it) })
        compose.onNodeWithTag("nav_History").performClick()
        shot("phone_H1_black")
    }

    @Test fun search() {
        launch()
        compose.onNodeWithTag("nav_Search").performClick()
        compose.onNodeWithText("Search library and sources").performTextInput("the")
        compose.onNodeWithText("the").performImeAction()
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("The", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_S1_dark")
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

    @Test fun libraryGrid() {
        launch(Theme.LIGHT, setup = { core ->
            core.browse(DEMO, null, null, emptyList(), 1).items.take(12).forEach { core.mangaWithChapters(DEMO, it.key); core.addToLibrary(DEMO, it.key, emptyList()) }
        })
        shot("tablet_L1_light")
    }

    @Test fun settings() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Settings").performClick()
        shot("tablet_T1_light")
    }
}
