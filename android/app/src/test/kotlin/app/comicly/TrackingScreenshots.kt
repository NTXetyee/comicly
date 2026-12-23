package app.comicly

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import androidx.compose.material3.Surface
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.CoreException
import app.comicly.core.OnboardingStep
import app.comicly.core.Theme
import app.comicly.core.Tracker
import app.comicly.core.TrackerOverview
import app.comicly.ui.ComiclyApp
import app.comicly.ui.onboarding.OnboardingScreen
import app.comicly.ui.onboarding.OnboardingUiState
import app.comicly.ui.tracking.LocalTracking
import app.comicly.ui.tracking.PasswordDialog
import app.comicly.ui.tracking.TrackingSettingsPage
import java.io.File
import java.time.Duration
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val NOW_PLUS_YEAR = 1_829_000_000L

abstract class TrackingShots : ScreenshotBase() {
    private val dispatcher = UnconfinedTestDispatcher()
    protected lateinit var rig: Rig

    /** Content over fake trackers on the real core. */
    protected fun tracked(
        theme: Theme = Theme.DARK,
        trueBlack: Boolean = false,
        setup: Rig.() -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        show(theme, trueBlack) { core ->
            val made = remember { Rig(core, dispatcher).also { rig = it; it.setup() } }
            CompositionLocalProvider(LocalTracking provides made.tracking) { content() }
        }
    }

    protected fun page(theme: Theme = Theme.DARK, trueBlack: Boolean = false, setup: Rig.() -> Unit = {}) =
        tracked(theme, trueBlack, setup) {
            Surface { TrackingSettingsPage(onBack = {}, onOpenSyncCenter = {}, onLinkTitles = {}) }
        }

    protected fun Rig.typical() {
        signedIn(Tracker.ANI_LIST, "NTXetyee", NOW_PLUS_YEAR)
        signedIn(Tracker.KITSU, "ntx")
        calls.titles = (1L..10L).map { trackedTitle(it, if (it <= 4) null else it) }
        calls.queue = listOf(queued("You're offline."))
    }

    protected fun sync() {
        compose.onNodeWithTag("sync_now").performClick()
        compose.waitForIdle()
    }

    protected fun onboarding(index: Int, theme: Theme = Theme.DARK, setup: Rig.() -> Unit = {}) {
        val steps = listOf(OnboardingStep.WELCOME, OnboardingStep.TRACKER, OnboardingStep.SOURCES, OnboardingStep.UPSCALING)
        tracked(theme, setup = setup) {
            val state = OnboardingUiState(loading = false, steps = steps, index = index, firstSync = index == steps.size)
            Surface { OnboardingScreen(state, {}, {}, {}) }
        }
    }

    protected fun overview(pulled: Boolean, waiting: UInt) =
        TrackerOverview(Tracker.ANI_LIST, 87u, 74u - waiting, 3u, waiting, 0u, 6u, pulled)
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class TrackingPhoneScreenshots : TrackingShots() {
    @Test fun signedOutDark() { page(); shot("phone_T7_out_dark") }
    @Test fun signedOutLight() { page(Theme.LIGHT); shot("phone_T7_out_light") }
    @Test fun signedInDark() { page { typical() }; sync(); shot("phone_T7_in_dark") }
    @Test fun signedInLight() { page(Theme.LIGHT) { typical() }; shot("phone_T7_in_light") }
    @Test fun signedInBlack() { page(trueBlack = true) { typical() }; shot("phone_T7_in_black") }

    @Test fun signedInLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        page { typical() }
        sync()
        shot("phone_T7_in_large")
        compose.onNodeWithTag("tracker_MANGA_BAKA").performScrollTo()
        shot("phone_T7_in_large_end")
    }

    @Test fun signInAgain() {
        page { typical() }
        rig.calls.syncAnswer = { throw CoreException.TrackerSignedOut("Sign in to AniList again.") }
        sync()
        shot("phone_T7_again_dark")
    }

    @Test fun picker() {
        page { typical() }
        compose.onNodeWithTag("change_preferred").performClick()
        shotTop("phone_T13_picker_dark")
        compose.onNodeWithTag("choice_MY_ANIME_LIST").performClick()
        shotTop("phone_T13_confirm_dark")
    }

    @Test fun pickerLight() {
        page(Theme.LIGHT) { typical() }
        compose.onNodeWithTag("change_preferred").performClick()
        shotTop("phone_T13_picker_light")
    }

    @Test fun progressSheet() {
        page(Theme.LIGHT) {
            typical()
            calls.overviewAnswer = overview(pulled = true, waiting = 10u)
        }
        compose.onNodeWithText("Sync progress").performClick()
        shotTop("phone_O5_sheet_light")
    }

    @Test fun passwordError() = password("phone_password_error_dark", Theme.DARK)

    @Test fun passwordErrorLargeLight() {
        RuntimeEnvironment.setFontScale(1.5f)
        password("phone_password_error_large_light", Theme.LIGHT)
    }

    /** A window with a text field never idles here, so the dialog is drawn from its view. */
    private fun password(name: String, theme: Theme) {
        var open by mutableStateOf(false)
        tracked(theme) {
            Button({ open = true }) { Text("open") }
            if (open) PasswordDialog(Tracker.KITSU, false, "Kitsu didn't accept that email or password.", { _, _ -> }, {})
        }
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("open").performClick()
        compose.mainClock.advanceTimeBy(1000)
        val view = ShadowDialog.getLatestDialog().window!!.decorView
        // Frozen clock: lay the window out and give it its frames by hand.
        val metrics = view.resources.displayMetrics
        repeat(3) {
            view.measure(
                View.MeasureSpec.makeMeasureSpec(metrics.widthPixels - 32, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(metrics.heightPixels - 64, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, view.measuredWidth, view.measuredHeight)
            compose.mainClock.advanceTimeByFrame()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
        }
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screenshots").mkdirs()
        File("build/screenshots/$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun onboardingSignedOut() { onboarding(1); shot("phone_O2_dark") }

    @Test fun onboardingConnected() {
        onboarding(1, Theme.LIGHT) { signedIn(Tracker.ANI_LIST, "NTXetyee") }
        shot("phone_O2_connected_light")
    }

    @Test fun onboardingLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        onboarding(1)
        shot("phone_O2_large")
    }

    @Test fun onboardingSync() {
        onboarding(4) {
            signedIn(Tracker.ANI_LIST, "NTXetyee")
            calls.overviewAnswer = overview(pulled = true, waiting = 10u)
        }
        shot("phone_O5_dark")
    }

    @Test fun settingsCard() {
        tracked(setup = { typical() }) { ComiclyApp() }
        compose.onNodeWithTag("nav_Settings").performClick()
        shot("phone_T1_tracker_dark")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class TrackingTabletScreenshots : TrackingShots() {
    private fun settings(theme: Theme = Theme.DARK, card: String = "AniList", setup: Rig.() -> Unit) {
        tracked(theme, setup = setup) { ComiclyApp() }
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithText(card).performClick()
    }

    @Test fun signedIn() { settings { typical() }; sync(); shot("tablet_T7_in_dark") }

    @Test fun signedOutLight() { settings(Theme.LIGHT, card = "No preferred tracker") {}; shot("tablet_T7_out_light") }

    @Test fun picker() {
        settings(Theme.LIGHT) { typical() }
        compose.onNodeWithTag("change_preferred").performClick()
        shotTop("tablet_T13_picker_light")
    }

    @Test fun progress() {
        settings {
            typical()
            calls.overviewAnswer = overview(pulled = true, waiting = 0u)
        }
        compose.onNodeWithText("Sync progress").performClick()
        shotTop("tablet_O5_sheet_dark")
    }

    @Test fun onboardingStep() { onboarding(1); shot("tablet_O2_dark") }

    @Test fun onboardingSync() {
        onboarding(4, Theme.LIGHT) {
            signedIn(Tracker.ANI_LIST, "NTXetyee")
            calls.overviewAnswer = overview(pulled = true, waiting = 10u)
        }
        shot("tablet_O5_light")
    }
}
