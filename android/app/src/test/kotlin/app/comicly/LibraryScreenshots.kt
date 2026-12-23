package app.comicly

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.CoverTitle
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.library.UpdatesRequest
import app.comicly.ui.ComiclyApp
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.browse.SourceScreen
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.updates.UpdatesScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Twelve titles with a mix of unread, partly read, read and foldered ones; returns the first title. */
private suspend fun shelf(core: CoreGateway, count: Int = 12): String {
    val items = core.browse(DEMO, null, null, emptyList(), 1).items.take(count)
    val weekend = core.folders().first { it.name == "Weekend" }.id
    items.forEachIndexed { i, manga ->
        val chapters = core.mangaWithChapters(DEMO, manga.key).chapters
        core.addToLibrary(DEMO, manga.key, if (i % 4 == 0) listOf(weekend) else emptyList())
        if (i % 3 == 1) core.call { markRead(DEMO, manga.key, chapters.map { it.key }, true) }
        if (i % 3 == 2) core.call { markRead(DEMO, manga.key, chapters.takeLast(3).map { it.key }, true) }
    }
    val first = items.first()
    val chapter = core.call { storedChapters(DEMO, first.key) }.last()
    core.call { recordProgress(DEMO, first.key, chapter, 1u, 10u) }
    core.recordOpened(DEMO, first.key)
    return first.title
}

abstract class LibraryShots : ScreenshotBase() {
    protected fun waitFor(description: String) = compose.waitUntil(10_000) {
        compose.onAllNodesWithContentDescription(description, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    /**
     * The open sheet drawn by its own window, over the page. Capturing its root shows only the page
     * once something else had a window or an animation first.
     */
    protected fun shotSheet(name: String) {
        compose.waitForIdle()
        val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        val decor = dialog.window!!.decorView
        val bitmap = android.graphics.Bitmap.createBitmap(decor.width, decor.height, android.graphics.Bitmap.Config.ARGB_8888)
        decor.draw(android.graphics.Canvas(bitmap))
        java.io.File("build/screenshots/$name.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun longPress(description: String) {
        compose.onAllNodesWithContentDescription(description, substring = true)[0].performTouchInput { longClick() }
        compose.waitForIdle()
    }

    /** The app or one screen on a given core. */
    protected fun showOn(core: CoreGateway, theme: Theme, screen: (@androidx.compose.runtime.Composable () -> Unit)? = null) {
        runBlocking { core.setSettings(core.settings().copy(theme = theme)) }
        compose.setContent {
            ComiclyTheme(theme = theme) {
                CompositionLocalProvider(LocalCoreGateway provides core) { if (screen == null) ComiclyApp() else screen() }
            }
        }
        compose.waitForIdle()
    }

    protected fun updatesCore(): CoreGateway = DiskCore(Dispatchers.Unconfined).let { disk ->
        runBlocking {
            disk.addWithUnreleased("demo-4", 3)
            disk.gateway.call { refreshLibrary() }
        }
        disk.gateway
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class PhoneLibraryScreenshots : LibraryShots() {
    @Test fun gridAndSelection() {
        var first = ""
        launch(Theme.DARK, setup = { first = shelf(it) })
        shot("phone_L1_library_dark")
        longPress(first)
        compose.onAllNodesWithContentDescription("unread", substring = true)[1].performClick()
        shot("phone_L5_selection_dark")
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithTag("remove_confirm").assertExists()
        shotSheet("phone_L5_remove_dark")
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Folders").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Save")).fetchSemanticsNodes().isNotEmpty() }
        shotSheet("phone_L5_folders_dark")
    }

    @Test fun displayListAndFilters() {
        launch(Theme.LIGHT, setup = { shelf(it) })
        compose.onNodeWithTag("library_display").performClick()
        shotTop("phone_L3_display_light")
        compose.onNodeWithText("List").performClick()
        compose.onNodeWithText("Unread").performScrollTo().performClick()
        compose.onNodeWithText("Unread count").performScrollTo().performClick()
        shotTop("phone_L3_display_on_light")
    }

    @Test fun listTrueBlack() {
        var first = ""
        launch(trueBlack = true, setup = {
            first = shelf(it)
            it.setSettings(it.settings().copy(libraryListView = true))
        })
        shot("phone_L2_list_black")
        longPress(first)
        shot("phone_L2_selection_black")
    }

    @Test fun nothingMatches() {
        launch(Theme.DARK, setup = { shelf(it) })
        compose.onNodeWithTag("library_display").performClick()
        compose.onNodeWithText("Downloaded").performScrollTo().performClick()
        shotTop("phone_L3_filter_dark")
        compose.onNodeWithText("Clear filters").assertExists()
        shot("phone_L12_nothing_dark")
    }

    @Test fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        var first = ""
        launch(Theme.LIGHT, setup = {
            first = shelf(it)
            it.setSettings(it.settings().copy(coverTitle = CoverTitle.BELOW))
        })
        shot("phone_L1_large_light")
        longPress(first)
        shot("phone_L5_large_light")
    }

    @Test fun largeTextBrowseAndSearch() {
        RuntimeEnvironment.setFontScale(1.5f)
        launch(Theme.DARK, setup = { shelf(it, 4) })
        compose.onNodeWithTag("nav_Browse").performClick()
        shot("phone_B1_large_dark")
        compose.onNodeWithTag("nav_Search").performClick()
        compose.onNodeWithText("Search library and sources").performTextInput("the")
        compose.onNodeWithText("the").performImeAction()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("See all")).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_S1_large_dark")
    }

    @Test fun notificationTapOpensUpdates() {
        launch()
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.runOnIdle { UpdatesRequest.open() }
        compose.onNodeWithText("No updates").assertExists()
        org.junit.Assert.assertFalse(UpdatesRequest.pending.value)
    }

    @Test fun updates() {
        val core = updatesCore()
        showOn(core, Theme.DARK) { UpdatesScreen(TabNavigator(rememberNavController()), onBack = {}) }
        shot("phone_L10_dark")
        longPress("Chapter")
        shot("phone_L10_selection_dark")
    }

    @Test fun updatesLight() {
        showOn(updatesCore(), Theme.LIGHT) { UpdatesScreen(TabNavigator(rememberNavController()), onBack = {}) }
        shot("phone_L10_light")
    }

    @Test fun browseSeveralLists() {
        val json = LocalList.list(
            "Extra list",
            LocalList.source("test.alpha", "Alpha Reader", "fr"),
            LocalList.source("test.beta", "Beta Shelf", "de", rating = 2),
            LocalList.source("test.gamma", "Gamma Pages", "multi", rating = 1),
        )
        LocalList(mapOf("index.json" to json)).use { server ->
            launch(Theme.DARK, setup = { it.addSourceList(server.url("index.json")) })
            compose.onNodeWithTag("nav_Browse").performClick()
            shot("phone_B1_lists_dark")
            compose.onNodeWithTag("browse_find").performTextInput("zzz")
            shot("phone_B1_none_dark")
        }
    }

    @Test fun sourceLists() {
        val json = LocalList.list("Extra list", LocalList.source("test.alpha", "Alpha Reader", "fr"))
        LocalList(mapOf("index.json" to json)).use { server ->
            launch(Theme.LIGHT, setup = { it.addSourceList(server.url("index.json")) })
            compose.onNodeWithTag("nav_Browse").performClick()
            compose.onNodeWithTag("browse_list").assertExists()
            compose.onNodeWithContentDescription("Source Lists", ignoreCase = true).performClick()
            compose.onNodeWithContentDescription("Refresh source lists").performClick()
            compose.waitForIdle()
            shot("phone_T9_light")
        }
    }

    @Test fun sourcePage() {
        launch(Theme.DARK, setup = { shelf(it, 3) })
        compose.onNodeWithTag("nav_Browse").performClick()
        compose.onNodeWithTag("source_$DEMO").performClick()
        waitFor("The")
        shot("phone_B2_source_dark")
        compose.onNodeWithContentDescription("Filters").performClick()
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Reset")).fetchSemanticsNodes().isNotEmpty() }
        shotSheet("phone_B3_filters_dark")
    }

    @Test fun sourceError() {
        show(Theme.LIGHT) { SourceScreen("test.gone", TabNavigator(rememberNavController())) }
        shot("phone_B2_error_light")
    }

    @Test fun search() {
        launch(Theme.DARK, setup = { shelf(it, 4) })
        compose.onNodeWithTag("nav_Search").performClick()
        shot("phone_S1_start_dark")
        compose.onNodeWithText("Search library and sources").performTextInput("the")
        compose.onNodeWithText("the").performImeAction()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("See all")).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_S1_results_dark")
        compose.onNodeWithText("See all").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("source_grid")).fetchSemanticsNodes().isNotEmpty() }
        shot("phone_B2_see_all_dark")
    }

    @Test fun librarySettings() {
        launch(Theme.DARK)
        compose.onNodeWithTag("nav_Settings").performClick()
        compose.onNodeWithTag("settings_library").performClick()
        shot("phone_T3_dark")
        compose.onNodeWithText("Skip titles not started").performScrollTo()
        shot("phone_T3_bottom_dark")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class TabletLibraryScreenshots : LibraryShots() {
    @Test fun library() {
        var first = ""
        launch(Theme.DARK, setup = { first = shelf(it) })
        shot("tablet_L1_library_dark")
        longPress(first)
        shot("tablet_L5_selection_dark")
    }

    @Test fun notificationTapOpensUpdates() {
        launch()
        compose.runOnIdle { UpdatesRequest.open() }
        compose.onNodeWithText("No updates").assertExists()
    }

    @Test fun updates() {
        showOn(updatesCore(), Theme.LIGHT)
        compose.onNodeWithTag("nav_Updates").performClick()
        shot("tablet_L10_light")
    }

    @Test fun browse() {
        launch(Theme.LIGHT)
        compose.onNodeWithTag("nav_Browse").performClick()
        shot("tablet_B1_light")
    }

    @Test fun search() {
        launch(trueBlack = true, setup = { shelf(it, 4) })
        compose.onNodeWithTag("nav_Search").performClick()
        compose.onNodeWithText("Search library and sources").performTextInput("the")
        compose.onNodeWithText("the").performImeAction()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("See all")).fetchSemanticsNodes().isNotEmpty() }
        shot("tablet_S1_black")
    }
}
