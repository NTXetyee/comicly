package app.comicly

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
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

/** UI smoke test on the JVM: the app shell launches on a phone and the tabs switch. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi", application = Application::class)
class AppSmokeTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun launchesAndSwitchesTabs() {
        compose.setContent {
            ComiclyTheme {
                CompositionLocalProvider(LocalCoreGateway provides FakeCoreGateway()) { ComiclyApp() }
            }
        }
        compose.onNodeWithText("Your library is empty").assertIsDisplayed()

        compose.onNodeWithTag("nav_Browse").performClick()
        compose.onNodeWithText("No sources yet").assertIsDisplayed()

        compose.onNodeWithTag("nav_History").performClick()
        compose.onNodeWithText("No reading history").assertIsDisplayed()

        compose.onNodeWithTag("nav_Search").performClick()
        compose.onNodeWithText("Nothing to search yet").assertIsDisplayed()

        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_appearance").performClick()
        compose.onNodeWithText("True black").assertIsDisplayed()

        // F1: re-tapping the current tab pops back to its root.
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithText("Search settings").assertIsDisplayed()
    }
}
