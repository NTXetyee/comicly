package app.comicly

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Uses the shrunk app on a real Android the way a reader would, and photographs every step. A step
 * that fails doesn't end the walk: one run shows everything that is wrong.
 */
@RunWith(AndroidJUnit4::class)
class WalkthroughTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val failures = mutableListOf<String>()

    private fun step(name: String, block: () -> Unit) {
        try {
            block()
            compose.waitForIdle()
            Device.shot(name)
        } catch (e: Throwable) {
            failures += "$name: ${e.message?.lineSequence()?.take(6)?.joinToString(" | ") ?: e.toString()}"
            Device.shot("FAILED_$name")
        }
    }

    private fun tap(matcher: SemanticsMatcher) {
        compose.waitFor(matcher)
        compose.onAllNodes(matcher).onFirst().performClick()
        compose.waitForIdle()
    }

    private fun tapTag(tag: String) = tap(hasTestTag(tag))
    private fun tapText(text: String) = tap(hasText(text))
    private fun tapIcon(description: String) = tap(hasContentDescription(description))
    private fun back() {
        Espresso.pressBack()
        compose.waitForIdle()
    }

    private val reader get() = compose.onNodeWithTag("reader")
    private fun tapReader(x: Float) {
        reader.performTouchInput { click(Offset(width * x, height / 2f)) }
        // The middle waits for a second tap before it counts as one.
        Thread.sleep(500)
        compose.waitForIdle()
    }

    private fun waitForPage(number: Int) = compose.waitFor(hasContentDescription("Page $number", substring = true), 30_000)

    private fun setMode(name: String) {
        if (!compose.exists(hasContentDescription("Reader settings"))) tapReader(0.5f)
        tapIcon("Reader settings")
        tapText(name)
    }

    @Test
    fun walk() {
        onboarding()
        browseAndAdd()
        read()
        otherTabs()
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())
    }

    private fun onboarding() {
        compose.waitUntil(20_000) { compose.exists(hasTestTag("onboarding_next")) || compose.exists(hasTestTag("nav_Library")) }
        var n = 0
        while (compose.exists(hasTestTag("onboarding_next")) && n < 8) step("onboarding_${++n}") {
            Device.shot("onboarding_page_$n")
            compose.onNodeWithTag("onboarding_next").performClick()
        }
    }

    private fun browseAndAdd() {
        step("library_empty") { compose.waitFor(hasTestTag("nav_Library")) }
        step("browse") { tapTag("nav_Browse") }
        step("source") {
            tapTag("source_comicly.demo")
            compose.waitFor(hasText("The Silent Blade"))
            // Covers come over the network.
            Thread.sleep(3000)
        }
        step("title") {
            tapText("The Silent Blade")
            compose.waitFor(hasTestTag("resume_button"))
            Thread.sleep(1500)
        }
        step("folders") { tapTag("library_button") }
        step("title_added") {
            tapTag("folder_confirm")
            compose.waitFor(hasText("In library"))
        }
    }

    private fun read() {
        step("reader_open") {
            tapTag("resume_button")
            waitForPage(1)
        }
        for ((mode, name) in listOf("Right to left" to "rtl", "Left to right" to "ltr", "Vertical" to "vertical", "Long strip" to "strip")) {
            step("reader_settings_$name") { setMode(mode) }
            step("reader_$name") { back() }
        }
        step("reader_strip_scrolled") {
            reader.performTouchInput { swipeUp(durationMillis = 300) }
            Thread.sleep(1500)
        }
        step("reader_ltr_turned") {
            setMode("Left to right")
            back()
            reader.performTouchInput { swipeLeft() }
            compose.waitForIdle()
            tapReader(0.95f)
        }
        step("reader_page_menu") {
            reader.performTouchInput { longClick(center) }
            compose.waitFor(hasText("Save image"))
        }
        step("reader_chapters") {
            back()
            if (!compose.exists(hasContentDescription("Chapters"))) tapReader(0.5f)
            tapIcon("Chapters")
        }
        step("reader_end") {
            back()
            repeat(12) { if (!compose.exists(hasText("Finished"))) tapReader(0.95f) }
            compose.onNodeWithText("Finished").assertIsDisplayed()
        }
        step("reader_next_chapter") {
            tapText("Continue")
            waitForPage(1)
        }
        step("title_after_reading") {
            tapReader(0.95f)
            back()
            compose.waitFor(hasTestTag("resume_button"))
        }
        step("reader_resumed") {
            tapTag("resume_button")
            waitForPage(2)
        }
        step("title_selection") {
            back()
            compose.waitFor(hasTestTag("resume_button"))
            val chapter = compose.onNodeWithText("Vol. 1 Chapter 2")
            chapter.performScrollTo()
            chapter.performTouchInput { longClick() }
            compose.waitFor(hasTestTag("selection_bar"))
        }
        step("title_selection_ended") { back() }
    }

    private fun otherTabs() {
        step("history") { tapTag("nav_History") }
        step("search") { tapTag("nav_Search") }
        step("library") { tapTag("nav_Library") }
        step("settings") { tapTag("nav_Settings") }
        step("settings_reader") {
            tapTag("settings_reader")
            compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        }
    }
}
