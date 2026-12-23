package app.comicly

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.ui.ComiclyApp
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.theme.ComiclyTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** UI smoke test on the JVM with the real core (demo source): tabs, browse, add to library. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi", application = Application::class)
class AppSmokeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun launchesSwitchesTabsAndAddsATitle() {
        compose.setContent {
            ComiclyTheme {
                CompositionLocalProvider(LocalCoreGateway provides testCore()) { ComiclyApp() }
            }
        }
        compose.onNodeWithText("Your library is empty").assertIsDisplayed()

        compose.onNodeWithTag("nav_History").performClick()
        compose.onNodeWithText("No reading history").assertIsDisplayed()

        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_appearance").performClick()
        compose.onNodeWithText("Library grid").assertIsDisplayed()
        // W2: only offered while the app is dark, and this test runs in light mode.
        compose.onNodeWithText("True black").assertDoesNotExist()
        // F1: re-tapping the current tab pops back to its root.
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithText("Search settings").assertIsDisplayed()

        // Browse → demo source → first title → add to library (folder picker).
        compose.onNodeWithTag("nav_Browse").performClick()
        compose.onNodeWithTag("source_$DEMO").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("The", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("The", substring = true)[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithTagExists("library_button") }
        compose.onNodeWithTag("library_button").performClick()
        compose.onNodeWithTag("folder_confirm").performClick()
        compose.onNodeWithText("In library").assertIsDisplayed()
        // F1 again: Browse pops back to its root.
        compose.onNodeWithTag("nav_Browse").performClick()
        compose.onNodeWithText("Installed").assertIsDisplayed()

        compose.onNodeWithTag("nav_Library").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("The", substring = true).fetchSemanticsNodes().isNotEmpty() }
    }
}

private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagExists(tag: String): Boolean =
    onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()
