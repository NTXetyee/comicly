package app.comicly

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.OnboardingStep
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** On-device smoke test with the real Rust core: launch, switch tabs, open Settings › About. */
@RunWith(AndroidJUnit4::class)
class AppLaunchTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun launchesWithCoreAndSwitchesTabs() {
        // First launch: skip the onboarding steps.
        repeat(OnboardingStep.entries.size) {
            if (compose.onAllNodesWithTag("onboarding_skip").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithTag("onboarding_skip").performClick()
                compose.waitForIdle()
            }
        }
        compose.onNodeWithTag("nav_Library").assertIsDisplayed()
        compose.onNodeWithTag("nav_Browse").performClick()
        compose.onNodeWithText("No sources yet").assertIsDisplayed()
        compose.onNodeWithTag("nav_Search").performClick()
        compose.onNodeWithTag("nav_History").performClick()
        compose.onNodeWithText("No reading history").assertIsDisplayed()
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_about").performScrollTo().performClick()
        compose.onNodeWithText("Core", substring = true).assertIsDisplayed()
    }
}
