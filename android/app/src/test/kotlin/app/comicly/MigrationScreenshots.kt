package app.comicly

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.ui.migration.ChangeSourceContent
import app.comicly.ui.migration.ChangeSourceSheet
import app.comicly.ui.migration.ChangeSourceUiState
import app.comicly.ui.migration.MoveTitlesScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

abstract class MigrationShots : ScreenshotBase() {
    /** Library titles with some chapters read, and the second demo source to move them to. */
    private suspend fun prepare(core: CoreGateway, count: Int): List<Long> {
        val ids = stock(core, count)
        core.installSource(DEMO_JA)
        return ids
    }

    protected fun sheet(theme: Theme = Theme.DARK, black: Boolean = false, second: Boolean = true) {
        var id = 0L
        show(theme, black, setup = { id = if (second) prepare(it, 1).first() else stock(it, 1).first() }) {
            Backdrop()
            ChangeSourceSheet(id, {}, { _, _ -> })
        }
        settle()
    }

    protected fun move(theme: Theme = Theme.DARK, black: Boolean = false): CoreGateway {
        var ids = emptyList<Long>()
        return show(theme, black, setup = { ids = prepare(it, 3) }) { MoveTitlesScreen(ids) {} }
    }

    protected fun settle() {
        repeat(3) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(500)
        }
    }

    protected fun pickFirst() {
        compose.onAllNodes(androidx.compose.ui.test.hasText("% match", substring = true))[0].performClick()
        settle()
    }

    protected fun review() {
        compose.onNodeWithTag("move_action").performClick()
        settle()
    }

    /** Picks the best match for the first [count] titles, leaving the rest. */
    protected fun correct(count: Int, shoot: String? = null) {
        listOf("The Silent Blade", "The Crimson Blade", "The Last Blade").take(count).forEachIndexed { i, name ->
            compose.onAllNodes(androidx.compose.ui.test.hasText(name) and androidx.compose.ui.test.hasClickAction())[0].performClick()
            settle()
            if (i == 0 && shoot != null) shotTop(shoot)
            compose.onAllNodes(
                androidx.compose.ui.test.hasText("% match", substring = true) and
                    androidx.compose.ui.test.hasAnyAncestor(hasTestTag("correction")),
            )[0].performClick()
            settle()
        }
    }

    protected fun searching(theme: Theme = Theme.DARK) {
        show(theme) {
            Backdrop()
            Searching()
        }
        settle()
    }
}

/** Stands for the page under a sheet. */
@androidx.compose.runtime.Composable
private fun Backdrop() {
    androidx.compose.material3.Surface(androidx.compose.ui.Modifier.fillMaxSize()) {}
}

@OptIn(ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
private fun Searching() {
    ModalBottomSheet(onDismissRequest = {}, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        ChangeSourceContent(ChangeSourceUiState(currentName = "Demo", currentLanguage = "en", currentChapters = 12), {}, {}, {}, {}, {}, {}, {})
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class MigrationPhoneScreenshots : MigrationShots() {
    @Test fun sheetDark() { sheet(); shotTop("phone_M10_sheet_dark") }
    @Test fun sheetLight() { sheet(Theme.LIGHT); shotTop("phone_M10_sheet_light") }
    @Test fun sheetBlack() { sheet(black = true); pickFirst(); shotTop("phone_M10_picked_black") }
    @Test fun sheetPicked() { sheet(); pickFirst(); shotTop("phone_M10_picked_dark") }

    @Test fun sheetLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        sheet()
        pickFirst()
        shotTop("phone_M10_picked_large")
    }

    @Test fun sheetSearching() { searching(); shotTop("phone_M10_searching_dark") }
    @Test fun sheetNoOtherSource() { sheet(Theme.LIGHT, second = false); shotTop("phone_M10_no_source_light") }

    @Test fun sheetNothingFound() {
        sheet()
        compose.onNodeWithText("Search for another name").performTextInput("zzzz")
        compose.onNodeWithText("zzzz").performImeAction()
        settle()
        shotTop("phone_M10_nothing_dark")
    }

    @Test fun fromTheTitlePage() {
        var name = ""
        val core = launch(setup = { core ->
            val id = stock(core, 1).first()
            name = core.library(null).single { it.titleId == id }.name
            core.installSource(DEMO_JA)
        })
        compose.onAllNodesWithContentDescription(name, substring = true)[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("title_menu")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("title_menu").performClick()
        compose.onNodeWithText("Change source").performClick()
        settle()
        pickFirst()
        shotTop("phone_M10_over_title")
        compose.onNodeWithTag("switch_source").performClick()
        settle()
        shot("phone_M10_moved_title")
        assertEquals(DEMO_JA, runBlocking { core.library(null).single().sourceId })
    }

    @Test fun fromTheLibrarySelection() {
        var name = ""
        val core = launch(setup = { core ->
            val id = stock(core, 1).first()
            name = core.library(null).single { it.titleId == id }.name
            core.installSource(DEMO_JA)
        })
        compose.onAllNodesWithContentDescription(name, substring = true)[0].performTouchInput { longClick() }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Change source").performClick()
        settle()
        pickFirst()
        compose.onNodeWithTag("switch_source").performClick()
        settle()
        assertEquals(DEMO_JA, runBlocking { core.library(null).single().sourceId })
        shot("phone_M10_moved_library")
    }

    /** The whole way to the page for several titles, as the emulator walk goes it. */
    @Test fun severalFromTheLibrarySelection() {
        launch(setup = { core ->
            core.installSource(DEMO_JA)
            val titles = core.browse(DEMO, null, null, emptyList(), 1).items
            for (name in listOf("The Crimson Blade", "The Last Blade")) {
                val key = titles.first { it.title == name }.key
                core.mangaWithChapters(DEMO, key)
                core.addToLibrary(DEMO, key, emptyList())
            }
        })
        compose.waitUntil(5_000) { compose.onAllNodesWithContentDescription("The Last Blade", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithContentDescription("The Crimson Blade", substring = true)[0].performTouchInput { longClick() }
        compose.onAllNodesWithContentDescription("The Last Blade", substring = true)[0].performClick()
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Change source").performClick()
        settle()
        compose.onNodeWithTag("move_action").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("No clear match", substring = true).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_M10_several_from_library_dark")
        // Nothing moved, so both are still selected for another try.
        compose.onNodeWithTag("nav_Library").performClick()
        settle()
        compose.onNodeWithText("2 selected").assertExists()
    }

    @Test fun movePick() { move(); settle(); shot("phone_M10_move_pick_dark") }
    @Test fun moveReview() { move(Theme.LIGHT); review(); shot("phone_M10_move_review_light") }

    @Test fun moveCorrect() {
        move()
        review()
        correct(2, shoot = "phone_M10_correct_dark")
        shot("phone_M10_move_picked_dark")
        compose.onNodeWithTag("move_action").performClick()
        settle()
        shot("phone_M10_move_done_dark")
    }

    @Test fun moveLargeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        move(black = true)
        settle()
        shot("phone_M10_move_pick_large_black")
        review()
        correct(1)
        shot("phone_M10_move_review_large_black")
    }

    @Test fun selectionFolders() {
        var name = ""
        launch(Theme.LIGHT, setup = { core ->
            val id = stock(core, 1).first()
            name = core.library(null).single { it.titleId == id }.name
        })
        compose.onAllNodesWithContentDescription(name, substring = true)[0].performTouchInput { longClick() }
        compose.onNodeWithText("Folders").performClick()
        settle()
        compose.onNodeWithTag("new_folder_name").performTextInput("Later")
        compose.onNodeWithText("Create").performClick()
        settle()
        shotTop("phone_folders_selection_light")
    }

    @Test fun titleFolders() {
        launch(setup = { core -> stock(core, 1) })
        compose.onAllNodesWithContentDescription("The", substring = true)[0].performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("library_button")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("library_button").performClick()
        settle()
        compose.onNodeWithTag("new_folder_name").performTextInput("weekend")
        compose.onNodeWithText("Create").performClick()
        settle()
        shotTop("phone_folders_title_duplicate_dark")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class MigrationTabletScreenshots : MigrationShots() {
    @Test fun sheetDark() { sheet(); pickFirst(); shotTop("tablet_M10_picked_dark") }
    @Test fun sheetLight() { sheet(Theme.LIGHT); shotTop("tablet_M10_sheet_light") }
    @Test fun moveReview() { move(); review(); correct(1); shot("tablet_M10_move_review_dark") }
}
