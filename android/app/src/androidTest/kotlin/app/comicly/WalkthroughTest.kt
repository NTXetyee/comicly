package app.comicly

import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.Lifecycle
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
            // Idle comes before the last frames are on the screen.
            Thread.sleep(400)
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
    /** A title's cover, which reads out its name, badges and all; on the other source the name starts with "ja". */
    private val cover = hasContentDescription(TITLE, substring = true)

    /** Brings a row of the screen's list into view; the list holds only the rows near the screen. */
    private fun scrollTo(name: String) = compose.onNodeWithText(name).also {
        compose.waitFor(hasScrollToNodeAction())
        compose.onAllNodes(hasScrollToNodeAction()).onLast().performScrollToNode(hasText(name))
        compose.waitForIdle()
    }

    private fun tapIcon(description: String) = tap(hasContentDescription(description))
    private fun back() {
        Espresso.pressBack()
        compose.waitForIdle()
    }

    /** A finger reaches it: it isn't behind the system's bar at the bottom. */
    @Suppress("DEPRECATION") // The system's own way: R8 leaves nothing of ViewCompat for a test.
    private fun assertReachable(matcher: SemanticsMatcher) {
        val window = compose.activity.window.decorView
        val end = compose.onAllNodes(matcher).onFirst().fetchSemanticsNode().run { positionInWindow.y + size.height }
        val free = window.height - window.rootWindowInsets.systemWindowInsetBottom
        assertTrue("ends at $end, behind the system bar at $free", end <= free)
    }

    private val tablet get() = compose.activity.resources.configuration.smallestScreenWidthDp >= 600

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

    /** A part of the walk. It starts in the app where the tabs are, whatever a step that went wrong left open. */
    private fun part(name: String, block: () -> Unit) {
        try {
            // Not isAtLeast(RESUMED): Back on the app's first page leaves it.
            if (compose.activity.lifecycle.currentState != Lifecycle.State.RESUMED) {
                Device.shell("am start -n app.comicly/.MainActivity")
                Thread.sleep(2000)
            }
            // Onboarding has no tabs yet, and Back would leave the app.
            var tries = if (name == "onboarding") 6 else 0
            while (tries++ < 6 && !atTabs()) {
                Device.shell("input keyevent KEYCODE_BACK")
                Thread.sleep(700)
            }
            block()
        } catch (e: Throwable) {
            failures += "$name stopped: $e"
        }
    }

    /** One window and the tabs in it: no reader, no sheet, no dialog. */
    private fun atTabs() =
        compose.exists(hasTestTag("nav_Library")) && compose.onAllNodes(isRoot()).fetchSemanticsNodes().size == 1

    @Test
    fun walk() {
        part("onboarding", ::onboarding)
        part("browse", ::browseAndAdd)
        part("read", ::read)
        part("download", ::download)
        part("offline", ::readOffline)
        part("background", ::downloadInBackground)
        part("tabs", ::otherTabs)
        part("library", ::library)
        part("tracking", ::trackingSheet)
        part("change source", ::changeSource)
        part("settings", ::settings)
        part("upscaling", ::upscaling)
        part("sign-in", ::signIn)
        part("themes", ::themes)
        assertTrue(failures.joinToString("\n", prefix = "\n"), failures.isEmpty())
    }

    private fun onboarding() {
        compose.waitUntil(20_000) { compose.exists(hasTestTag("onboarding_next")) || compose.exists(hasTestTag("nav_Library")) }
        // The buttons exist before the first frame is on the screen; it has to follow.
        val since = SystemClock.elapsedRealtime()
        while (Device.blank() && SystemClock.elapsedRealtime() - since < 10_000) Thread.sleep(200)
        if (Device.blank()) failures += "launch: the screen is still blank after 10 s"
        Log.i("Walkthrough", "First frame ${SystemClock.elapsedRealtime() - since} ms after the page was there")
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
            compose.waitFor(cover)
            // Covers come over the network.
            Thread.sleep(3000)
        }
        step("title") {
            tap(cover)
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
            // Not far: cropped pages are short, and the last one is text without a menu.
            reader.performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.45f, durationMillis = 500) }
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
            // It is there, beside the screen, from the page before on.
            repeat(12) { if (!compose.onNodeWithText("Finished").isDisplayed()) tapReader(0.95f) }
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
            scrollTo("Vol. 1 Chapter 2").performTouchInput { longClick() }
            compose.waitFor(hasTestTag("selection_bar"))
            assertReachable(hasTestTag("selection_bar"))
        }
        step("title_selection_ended") { back() }
    }

    /** Opens one of the pages that are rail tabs on tablets and icons in the Library's bar on phones. */
    private fun openPage(name: String) {
        if (tablet) return tapTag("nav_$name")
        tapTag("nav_Library")
        // A second tap on the tab goes back to its first page.
        if (!compose.exists(hasTestTag("library_display"))) tapTag("nav_Library")
        tapIcon(name)
    }

    private fun openTitle() {
        tapTag("nav_Library")
        if (!compose.exists(hasTestTag("library_display"))) tapTag("nav_Library")
        tap(cover)
        compose.waitFor(hasTestTag("resume_button"))
    }

    private fun selectChapters(vararg names: String) = names.forEachIndexed { i, name ->
        val chapter = scrollTo(name)
        if (i == 0) chapter.performTouchInput { longClick() } else chapter.performClick()
        compose.waitForIdle()
    }

    private fun download() {
        Device.shell("pm grant app.comicly android.permission.POST_NOTIFICATIONS")
        step("download_queued") {
            openTitle()
            selectChapters("Vol. 1 Chapter 2")
            tapText("Download")
        }
        step("download_done") {
            compose.waitFor(hasContentDescription("Downloaded"), 90_000)
        }
        step("downloads_empty") {
            openPage("Downloads")
            compose.waitFor(hasText("No downloads"))
        }
    }

    private fun readOffline() {
        Device.network(false)
        try {
            Thread.sleep(3000)
            step("offline_title") { openTitle() }
            step("offline_reader") {
                scrollTo("Vol. 1 Chapter 2").performClick()
                compose.waitFor(hasTestTag("reader"))
                compose.waitUntil(20_000) { !compose.exists(hasTestTag("page_waiting")) }
                // Where it was left, not at the start.
                waitForPage(2)
                Thread.sleep(1000)
            }
            step("offline_queued") {
                back()
                selectChapters("Vol. 1 Chapter 3")
                tapText("Download")
                openPage("Downloads")
                compose.waitFor(hasText("Waiting for a connection"))
            }
        } finally {
            Device.network(true)
        }
        step("online_again") { compose.waitFor(hasText("No downloads"), 120_000) }
    }

    /** Queues chapters, leaves the app and looks at the notification. */
    private fun downloadInBackground() {
        step("background_queued") {
            openTitle()
            selectChapters("Vol. 1 Chapter 4", "Vol. 1 Chapter 5", "Vol. 1 Chapter 7")
            tapText("Download")
        }
        Device.shell("input keyevent KEYCODE_HOME")
        Device.shell("cmd statusbar expand-notifications")
        Thread.sleep(2500)
        Device.shot("background_notification")
        Thread.sleep(20_000)
        Device.shot("background_finished")
        Device.shell("cmd statusbar collapse")
        Device.shell("am start -n app.comicly/.MainActivity")
        Thread.sleep(2000)
        step("background_returned") { compose.waitFor(hasContentDescription("Downloaded")) }
    }

    private fun otherTabs() {
        step("updates") { openPage("Updates") }
        step("history") { tapTag("nav_History") }
        step("search_results") {
            tapTag("nav_Search")
            compose.onNode(hasSetTextAction()).performTextInput("blade")
            compose.onNode(hasSetTextAction()).performImeAction()
            compose.waitFor(cover)
            Thread.sleep(1500)
        }
    }

    private fun library() {
        step("library") {
            tapTag("nav_Library")
            if (!compose.exists(hasTestTag("library_display"))) tapTag("nav_Library")
            Thread.sleep(1000)
        }
        step("library_display") { tapTag("library_display") }
        step("library_selected") {
            back()
            compose.onAllNodes(cover).onFirst().performTouchInput { longClick() }
            compose.waitFor(hasContentDescription("End selection"))
            assertReachable(hasText("Remove"))
        }
        step("library_selection_ended") {
            back()
            compose.waitUntil(5_000) { !compose.exists(hasContentDescription("End selection")) }
        }
    }

    private fun trackingSheet() {
        step("tracking_sheet") {
            openTitle()
            tapTag("tracking_button")
            compose.waitFor(hasTestTag("sheet_connect"))
        }
        step("tracking_sheet_closed") {
            back()
            compose.waitUntil(5_000) { !compose.exists(hasTestTag("sheet_connect")) }
        }
    }

    /** To the demo's second source and back again, with what was read. */
    private fun changeSource() {
        step("change_source_other_installed") {
            tapTag("nav_Browse")
            if (!compose.exists(hasTestTag("browse_list"))) tapTag("nav_Browse")
            val install = hasTestTag("install_comicly.demo-ja")
            compose.onNodeWithTag("browse_list").performScrollToNode(install)
            tap(install)
            compose.waitFor(hasTestTag("source_comicly.demo-ja"))
        }
        // Several titles at once, up to the last step before they move. For one alone the sheet further down opens.
        val second = hasContentDescription("The Last Blade", substring = true)
        step("second_title_added") {
            tapTag("source_comicly.demo")
            tap(second)
            tapTag("library_button")
            tapTag("folder_confirm")
            compose.waitFor(hasText("In library"))
        }
        step("change_source_several") {
            tapTag("nav_Library")
            if (!compose.exists(hasTestTag("library_display"))) tapTag("nav_Library")
            compose.waitFor(second)
            compose.onAllNodes(cover).onFirst().performTouchInput { longClick() }
            tap(second)
            tapIcon("More options")
            tapText("Change source")
            compose.waitFor(hasTestTag("move_action"))
            assertReachable(hasTestTag("move_action"))
        }
        step("change_source_several_found") {
            // The one other source is picked already. "ja The Crimson Blade" is close, not the same.
            tapTag("move_action")
            compose.waitFor(hasText("No clear match", substring = true), 30_000)
            assertReachable(hasTestTag("move_action"))
        }
        step("change_source_several_left") {
            tapTag("nav_Library")
            // What didn't move is still selected; Back ends that.
            compose.waitFor(hasText("2 selected"))
            back()
            compose.waitFor(hasTestTag("library_display"))
        }
        step("change_source_sheet") {
            openTitle()
            tapTag("title_menu")
            tapText("Change source")
            compose.waitFor(hasText("% match", substring = true), 30_000)
        }
        step("change_source_moved") {
            tap(hasText("% match", substring = true))
            tapTag("switch_source")
            compose.waitUntil(30_000) { !compose.exists(hasText("Reading from")) }
            compose.waitFor(hasTestTag("resume_button"))
            Thread.sleep(1500)
        }
    }

    private fun openSettings(route: String) {
        tapTag("nav_Settings")
        val row = hasTestTag("settings_$route")
        if (!tablet && !compose.exists(row)) tapTag("nav_Settings")
        compose.waitFor(row)
        compose.onNode(row).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun settings() {
        step("settings") { tapTag("nav_Settings") }
        for (page in listOf("appearance", "library", "reader", "upscaling", "downloads", "tracking", "source_lists", "backups", "advanced", "about")) {
            step("settings_$page") { openSettings(page) }
        }
    }

    /** With whatever this emulator can run; it has no real GPU, so a page may take a while. */
    private fun upscaling() {
        step("upscaling_tested") {
            openSettings("upscaling")
            compose.waitUntil(120_000) { !compose.exists(hasText("Testing what this", substring = true)) }
        }
        if (compose.exists(hasText("upscale pages", substring = true))) return // "This phone can’t …"
        step("upscaling_on") { tapText("Upscale while reading") }
        step("upscaling_menu") {
            openTitle()
            tapTag("resume_button")
            waitForPage(1)
            reader.performTouchInput { longClick(center) }
            compose.waitFor(hasText("Compare"), 180_000)
        }
        step("upscaling_compare") {
            tapText("Compare")
            compose.waitFor(hasTestTag("compare_divider"))
            Thread.sleep(2000)
        }
        step("upscaling_reader_settings") {
            back()
            if (!compose.exists(hasContentDescription("Reader settings"))) tapReader(0.5f)
            tapIcon("Reader settings")
            compose.onNodeWithText("Upscale this title").performScrollTo()
        }
        step("upscaling_queued") {
            back()
            back()
            compose.waitFor(hasTestTag("resume_button"))
            selectChapters("Vol. 1 Chapter 8")
            tap(hasText("Download upscaled", substring = true))
            openPage("Downloads")
        }
        step("upscaling_downloaded") { compose.waitFor(hasText("No downloads"), 300_000) }
        step("upscaling_title") {
            openTitle()
            scrollTo("Vol. 1 Chapter 8")
            compose.waitFor(hasText("Upscaled 2×", substring = true))
        }
    }

    private fun signIn() {
        step("sign_in_password") {
            openSettings("tracking")
            tapTag("tracker_action_KITSU")
            compose.waitFor(hasTestTag("signin_user"))
        }
        step("sign_in_password_closed") { back() }
        // The tracker's own page in the browser, only looked at.
        step("sign_in_browser") {
            compose.onNodeWithTag("connect_preferred").performClick()
            Thread.sleep(8000)
            assertTrue("no browser came up", "app.comicly/" !in Device.shell("dumpsys activity activities").lineSequence().first { "ResumedActivity" in it })
        }
        // What the tracker's page does when the user says no.
        step("sign_in_refused") {
            Device.shell("am start -a android.intent.action.VIEW -d comicly://auth/anilist?error=access_denied")
            Thread.sleep(3000)
        }
        step("sign_in_ended") { if (compose.exists(hasText("OK"))) back() }
    }

    private fun themes() {
        for (theme in listOf("Light", "Dark")) {
            step("theme_$theme") {
                openSettings("appearance")
                tapText(theme)
            }
            step("theme_${theme}_library") {
                tapTag("nav_Library")
                if (!compose.exists(hasTestTag("library_display"))) tapTag("nav_Library")
            }
            step("theme_${theme}_title") { openTitle() }
        }
    }

    private companion object {
        /** The demo source's second title: twelve chapters of seven pages. */
        const val TITLE = "The Crimson Blade"
    }
}
