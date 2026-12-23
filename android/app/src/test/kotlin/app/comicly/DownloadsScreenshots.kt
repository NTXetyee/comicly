package app.comicly

import android.app.Application
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.DownloadState
import app.comicly.core.Theme
import app.comicly.downloads.HoldReason
import app.comicly.ui.downloads.DownloadRow
import app.comicly.ui.downloads.DownloadSettingsContent
import app.comicly.ui.downloads.DownloadSettingsUiState
import app.comicly.ui.downloads.DownloadsContent
import app.comicly.ui.downloads.DownloadsUiState
import app.comicly.ui.downloads.locationsOf
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun cover(name: String) = "https://covers.invalid/$name/300x450/c.png"

private fun row(
    id: Long,
    title: String,
    number: Float,
    state: DownloadState,
    done: Int = 0,
    total: Int? = null,
    error: String? = null,
    upscale: Int = 0,
) = DownloadRow(downloadItem(id, state, title, number, done, total, error, upscale), cover(title.filter { it.isLetter() }))

private val mixed = DownloadsUiState(
    loading = false,
    usedBytes = 1_524_000_000,
    rows = listOf(
        row(1, "Ashen Crown", 110f, DownloadState.DOWNLOADING, done = 14, total = 32),
        row(2, "Blade of the Ninth Sky", 431f, DownloadState.UPSCALING, done = 8, total = 40, upscale = 2),
        row(3, "Ashen Crown", 111f, DownloadState.QUEUED),
        row(4, "Blade of the Ninth Sky", 430f, DownloadState.WAITING_TO_UPSCALE, upscale = 2),
        row(5, "Starlit Orchard", 100f, DownloadState.QUEUED, upscale = 2),
        row(6, "Level 99 Janitor", 152f, DownloadState.FAILED, error = "page 3: network error: HTTP 500"),
        row(7, "The Very Long Title of a Story That Goes On and On Past Two Lines", 7.5f, DownloadState.FAILED, error = "https://site.invalid/c"),
    ),
)

private val waiting = DownloadsUiState(
    loading = false,
    held = setOf(HoldReason.NETWORK),
    rows = listOf(
        row(1, "Ashen Crown", 110f, DownloadState.PAUSED),
        row(2, "Ashen Crown", 111f, DownloadState.PAUSED),
    ),
)

private val settings = DownloadSettingsUiState(
    usedBytes = 1_524_000_000,
    locations = locationsOf("/data/downloads", File("/data/downloads"), listOf(File("/storage/card/downloads"))) { 12_000_000_000 },
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class DownloadsPhoneScreenshots : ScreenshotBase() {
    private fun queue(state: DownloadsUiState = mixed): @Composable () -> Unit = { DownloadsContent(state, onBack = {}) }

    @Test fun dark() { show { queue()() }; shot("phone_L11_dark") }
    @Test fun light() { show(Theme.LIGHT) { queue()() }; shot("phone_L11_light") }
    @Test fun black() { show(trueBlack = true) { queue()() }; shot("phone_L11_black") }

    @Test fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        show { queue()() }
        shot("phone_L11_large")
    }

    @Test fun offline() { show(Theme.LIGHT) { queue(waiting)() }; shot("phone_L11_offline_light") }

    @Test fun cancelAll() {
        show { queue()() }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Cancel all").assertExists()
        compose.onNodeWithText("Cancel all").performClick()
        compose.onNodeWithText("Cancel all 7 downloads?").assertExists()
        compose.mainClock.advanceTimeBy(1000)
        val dialog = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        java.io.File("build/screenshots/phone_L11_confirm_dark.png").outputStream()
            .use { dialog.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun empty() { show(Theme.LIGHT) { queue(DownloadsUiState(loading = false))() }; shot("phone_L11_empty_light") }

    @Test fun settingsNoCard() {
        launch()
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_downloads").performScrollTo().performClick()
        shot("phone_T6_dark")
    }

    @Test fun settingsCard() { show(Theme.LIGHT) { DownloadSettingsContent(settings, {}, {}) }; shot("phone_T6_card_light") }
    @Test fun settingsCardBlack() { show(trueBlack = true) { DownloadSettingsContent(settings, {}, {}) }; shot("phone_T6_card_black") }

    @Test fun settingsLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        show { DownloadSettingsContent(settings, {}, {}) }
        shot("phone_T6_card_large")
    }

    /** The whole way: library top bar to the queue, with chapters that could not be fetched. */
    @Test fun fromLibrary() {
        val core = launch()
        kotlinx.coroutines.runBlocking {
            val manga = core.browse(DEMO, null, null, emptyList(), 1).items.first()
            val chapters = core.mangaWithChapters(DEMO, manga.key).chapters.take(2)
            core.recordOpened(DEMO, manga.key)
            core.call { pauseDownloads(); enqueueDownloads(DEMO, manga.key, chapters) }
        }
        compose.onNodeWithContentDescription("Downloads").performClick()
        compose.waitUntil(5000) { compose.onAllNodes(androidx.compose.ui.test.hasText("Paused")).fetchSemanticsNodes().size == 2 }
        shot("phone_L11_live_dark")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-mdpi", application = Application::class)
class DownloadsTabletScreenshots : ScreenshotBase() {
    @Test fun dark() { show { DownloadsContent(mixed, onBack = null) }; shot("tablet_L11_dark") }
    @Test fun light() { show(Theme.LIGHT) { DownloadsContent(mixed, onBack = null) }; shot("tablet_L11_light") }

    @Test fun tabEmpty() {
        launch()
        compose.onNodeWithTag("nav_Downloads").performClick()
        shot("tablet_L11_empty_dark")
    }

    @Test fun settingsPage() {
        launch()
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_downloads").performScrollTo().performClick()
        shot("tablet_T6_dark")
    }
}
