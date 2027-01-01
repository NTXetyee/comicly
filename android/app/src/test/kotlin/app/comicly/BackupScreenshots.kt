package app.comicly

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.backup.ImportStage
import app.comicly.backup.ImportState
import app.comicly.backup.SearchProgress
import app.comicly.core.BackupApp
import app.comicly.core.BackupSettings
import app.comicly.core.BackupSummary
import app.comicly.core.ImportResult
import app.comicly.core.Theme
import app.comicly.core.UnsourcedTitle
import app.comicly.ui.backup.BackupsActions
import app.comicly.ui.backup.BackupsContent
import app.comicly.ui.backup.BackupsUiState
import app.comicly.ui.backup.ImportActions
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class BackupScreenshots : ScreenshotBase() {
    private val summary = BackupSummary(
        BackupApp.MIHON, 1_798_000_000, 128u, 120u, 4u, 3_210u, emptyList(), emptyList(), listOf("First source", "Second source"), 90u, true,
    )
    private val titles = (1L..9L).map { UnsourcedTitle(it, "Imported title $it", "mihon:$it", "k$it", "First source") }
    private val result = ImportResult(120u, 8u, 4u, 3_190u, emptyList(), 81u, titles, listOf("Second source couldn’t be searched: it didn’t answer."), false)
    private val page = BackupsUiState(loading = false, settings = BackupSettings(true, null, 1_798_000_000, null), tracker = "AniList")

    private fun page(state: BackupsUiState = page, import: ImportState = ImportState(), theme: Theme = Theme.DARK, black: Boolean = false, actions: BackupsActions = BackupsActions(), importActions: ImportActions = ImportActions()) =
        show(theme, black) { BackupsContent(state, import, onBack = {}, importActions = importActions, actions = actions) }

    @Test fun nothingYet() { page(); shot("phone_T10_dark") }
    @Test fun light() { page(page.copy(savedTo = "Documents/Comicly backup 2026-12-29.comicly", folder = "Documents/Comicly"), theme = Theme.LIGHT); shot("phone_T10_light") }
    @Test fun preview() { page(import = ImportState(ImportStage.PREVIEW, summary, installedSources = 3), black = true); shot("phone_T10_preview_black") }
    @Test fun importing() { page(import = ImportState(ImportStage.IMPORTING, progress = SearchProgress(40, 90, 31))); shot("phone_T10_importing_dark") }

    @Test fun largeText() {
        RuntimeEnvironment.setFontScale(2f)
        page(import = ImportState(ImportStage.PREVIEW, summary, installedSources = 3), theme = Theme.LIGHT)
        shot("phone_T10_preview_large")
    }

    @Test fun problems() {
        page(page.copy(folder = "Card", folderFailed = true, settings = page.settings!!.copy(lastError = "The backup couldn't be saved: disk full")))
        shot("phone_T10_problems_dark")
    }

    @Test fun `after an import the titles that need something are listed, a few at first`() {
        var opened: UnsourcedTitle? = null
        page(page.copy(unsourced = titles, toSend = titles.take(2)), ImportState(ImportStage.DONE, result = result), Theme.LIGHT, actions = BackupsActions(open = { opened = it }))
        shot("phone_T10_result_light")
        val list = compose.onNodeWithTag("backups")
        list.performScrollToNode(hasText("Show all 9"))
        compose.onNodeWithText("Imported title 6").assertDoesNotExist()
        compose.onNodeWithText("Show all 9").performClick()
        list.performScrollToNode(hasText("Imported title 9"))
        compose.onNodeWithText("Imported title 9").performClick()
        assertEquals(titles[8], opened)
        list.performScrollToNode(hasText("Send"))
        compose.onNodeWithTag("send_imported").assertIsDisplayed()
        shot("phone_T10_lists_light")
    }
}
