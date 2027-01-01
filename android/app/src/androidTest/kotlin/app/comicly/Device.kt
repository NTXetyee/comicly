package app.comicly

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.graphics.scale
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import app.comicly.core.OnboardingStep
import java.io.File

typealias AppRule = AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity>

fun AppRule.exists(matcher: SemanticsMatcher) = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

@OptIn(ExperimentalTestApi::class)
fun AppRule.waitFor(matcher: SemanticsMatcher, millis: Long = 20_000) = waitUntilAtLeastOneExists(matcher, millis)

/** First launch: skips every step. Later tests in the run find the app set up already. */
fun AppRule.skipOnboarding() {
    waitUntil(20_000) { exists(hasTestTag("onboarding_skip")) || exists(hasTestTag("onboarding_next")) || exists(hasTestTag("nav_Library")) }
    repeat(OnboardingStep.entries.size + 1) {
        val button = listOf("onboarding_skip", "onboarding_next").firstOrNull { onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() } ?: return
        onNodeWithTag(button).performClick()
        waitForIdle()
    }
}

/** What happens outside the app's own windows: screenshots, the network, permissions. */
object Device {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private var shots = 0

    /** The whole screen as it is, system bars included, small enough to print to the CI log. */
    fun shot(name: String) {
        val full = instrumentation.uiAutomation.takeScreenshot() ?: return
        val factor = if (full.width > full.height) 1100f / full.width else 480f / full.width
        val small = full.copy(Bitmap.Config.ARGB_8888, false).scale((full.width * factor).toInt(), (full.height * factor).toInt())
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "shots").apply { mkdirs() }
        File(dir, "%02d_%s.jpg".format(++shots, name)).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 80, it) }
    }

    /** Whether the middle of the screen is one flat colour: the app is there but hasn't drawn yet. */
    fun blank(): Boolean {
        val full = instrumentation.uiAutomation.takeScreenshot()?.copy(Bitmap.Config.ARGB_8888, false) ?: return true
        val first = full.getPixel(full.width / 2, full.height / 2)
        for (y in full.height / 10 until full.height * 8 / 10 step 8) {
            for (x in 0 until full.width step 8) if (full.getPixel(x, y) != first) return false
        }
        return true
    }

    fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }

    fun network(on: Boolean) {
        val word = if (on) "enable" else "disable"
        shell("svc wifi $word")
        shell("svc data $word")
    }
}
