package app.comicly

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.core.graphics.withTranslation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.ChapterProgress
import app.comicly.core.DownloadState
import app.comicly.core.MangaStatus
import app.comicly.core.ResumePoint
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.title.ChapterRow
import app.comicly.ui.title.ExportDialog
import app.comicly.ui.title.ExportState
import app.comicly.ui.title.RemoveDialog
import app.comicly.ui.title.TitleActions
import app.comicly.ui.title.TitlePage
import app.comicly.ui.title.TitleUiState
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The demo's first title with every kind of row: read, in progress, each download state, locked. */
private suspend fun mixedState(core: CoreGateway): TitleUiState {
    val item = core.browse(DEMO, null, null, emptyList(), 1).items.first()
    val result = core.mangaWithChapters(DEMO, item.key)
    // Demo titles are short: a longer list, newest first.
    val chapters = (12 downTo 1).map { n ->
        result.chapters.first().copy(key = "$n", number = n.toFloat(), title = "The road".takeIf { n % 3 == 0 })
    }
    val last = chapters.size - 1
    val rows = chapters.mapIndexed { i, chapter ->
        val base = ChapterRow(chapter)
        when (i) {
            0 -> base.copy(chapter = chapter.copy(locked = true))
            1 -> base.copy(queueState = DownloadState.QUEUED)
            2 -> base.copy(queueState = DownloadState.DOWNLOADING, downloadFraction = 0.35f)
            3 -> base.copy(downloaded = true)
            4 -> base.copy(downloaded = true, upscaledScale = 2)
            5 -> base.copy(queueState = DownloadState.FAILED)
            6 -> base.copy(progress = ChapterProgress(chapter.key, false, 11u, 40u, 0), isResume = true)
            last -> base.copy(progress = ChapterProgress(chapter.key, true, 0u, 40u, 0), downloaded = true)
            else -> base.copy(progress = if (i > 6) ChapterProgress(chapter.key, true, 0u, 40u, 0) else null)
        }
    }
    return TitleUiState(
        sourceId = DEMO,
        loading = false,
        title = result.details.title,
        coverUrl = result.details.coverUrl,
        details = result.details,
        sourceName = "Comicly Demo",
        rows = rows,
        resume = ResumePoint(chapters[6], 11u, true),
        titleId = 1,
    )
}

abstract class TitleShots : ScreenshotBase() {
    /**
     * The screen with every window over it (menus, sheets, dialogs), drawn from the views: a
     * capture of such a window alone comes out blank here.
     */
    protected fun shotWindows(name: String) {
        repeat(3) {
            compose.waitForIdle()
            compose.mainClock.advanceTimeBy(500)
        }
        compose.runOnUiThread {
            val views = WindowInspector.getGlobalWindowViews()
            val screen = views.first()
            val bitmap = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            views.forEachIndexed { index, view ->
                if (index > 0 && view.width < screen.width) {
                    val at = IntArray(2).also(view::getLocationOnScreen)
                    canvas.withTranslation(at[0].toFloat(), at[1].toFloat()) { view.draw(this) }
                } else {
                    view.draw(canvas)
                }
            }
            val dir = File("build/screenshots").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    protected fun page(theme: Theme = Theme.DARK, black: Boolean = false, wide: Boolean = false, change: (TitleUiState) -> TitleUiState = { it }) {
        lateinit var state: TitleUiState
        show(theme, black, setup = { state = change(mixedState(it)) }) { TitlePage(state, wide, TitleActions()) }
    }

    /** The whole app, on the page of a title that is in the library. */
    protected fun openInApp(theme: Theme = Theme.DARK, black: Boolean = false, inLibrary: Boolean = true) {
        lateinit var name: String
        launch(theme, black, setup = { core ->
            val item = core.browse(DEMO, null, null, emptyList(), 1).items.first()
            name = item.title
            core.mangaWithChapters(DEMO, item.key)
            core.recordOpened(DEMO, item.key)
            if (inLibrary) core.addToLibrary(DEMO, item.key, emptyList())
        })
        if (inLibrary) {
            compose.onAllNodesWithContentDescription(name, substring = true)[0].performClick()
        } else {
            compose.onNodeWithTag("nav_History").performClick()
            compose.onNodeWithContentDescription("Options for $name").performClick()
            compose.onNodeWithText("Go to title").performClick()
        }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("library_button")).fetchSemanticsNodes().isNotEmpty() }
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class TitlePhoneScreenshots : TitleShots() {
    @Test fun inLibrary() { openInApp(); shot("phone_M1_library_dark") }
    @Test fun notInLibrary() { openInApp(Theme.LIGHT, inLibrary = false); shot("phone_M2_light") }
    @Test fun black() { openInApp(black = true); shot("phone_M1_library_black") }
    @Test fun rows() { page(); shot("phone_M1_rows_dark") }
    @Test fun rowsLight() { page(Theme.LIGHT); shot("phone_M1_rows_light") }

    @Test fun selection() {
        openInApp()
        val rows = compose.onAllNodes(androidx.compose.ui.test.hasText("Chapter", substring = true) and androidx.compose.ui.test.hasClickAction())
        rows[1].performTouchInput { longClick() }
        compose.waitForIdle()
        rows[2].performClick()
        shot("phone_M4_selection_dark")
    }

    /** The bar takes the place of the rows at the bottom; the one that was held stays in view. */
    @Test fun selectionAtTheBottom() {
        lateinit var full: TitleUiState
        var selected by mutableStateOf(emptySet<String>())
        show(setup = { full = mixedState(it) }) {
            TitlePage(full.copy(selected = selected), wide = false, TitleActions(toggle = { selected = setOf(it) }))
        }
        val bottom = compose.onRoot().fetchSemanticsNode().size.height
        val rows = compose.onAllNodes(hasText("Chapter", substring = true) and hasClickAction())
        val last = rows.fetchSemanticsNodes().indexOfLast { it.positionInRoot.y < bottom - 20 }
        rows[last].performTouchInput { longClick(topCenter + Offset(0f, 10f)) }
        shot("phone_M4_bottom_dark")
        val row = compose.onNode(isOn()).fetchSemanticsNode()
        val bar = compose.onNodeWithTag("selection_bar").fetchSemanticsNode().positionInRoot.y
        assertTrue("the chapter ends at ${row.positionInRoot.y + row.size.height}, the bar starts at $bar", row.positionInRoot.y + row.size.height <= bar)
    }

    @Test fun selectionMixed() {
        page(Theme.LIGHT) { s -> s.copy(selected = s.rows.slice(3..7).map { it.key }.toSet()) }
        shot("phone_M4_selection_light")
    }

    @Test fun selectionMore() {
        page(black = true) { s -> s.copy(selected = setOf(s.rows[3].key)) }
        compose.onNodeWithText("More").performClick()
        shotWindows("phone_M4_more_black")
    }

    @Test fun overflow() {
        openInApp()
        compose.onNodeWithTag("title_menu").performClick()
        shotWindows("phone_M1_overflow_dark")
    }

    @Test fun folders() {
        openInApp(Theme.LIGHT, inLibrary = false)
        compose.onNodeWithTag("library_button").performClick()
        shotWindows("phone_M9_light")
    }

    @Test fun remove() {
        show { RemoveDialog("Ashen Crown", false, {}, {}) }
        shotWindows("phone_M11_dark")
    }

    @Test fun exportRunning() {
        show { ExportDialog(ExportState.Running("Documents/Ashen Crown - 12 chapters.zip", 12, 30, 100), {}, {}) }
        shotWindows("phone_export_running_dark")
    }

    @Test fun exportFailed() {
        show(Theme.LIGHT) { ExportDialog(ExportState.Failed("Documents/a.cbz", UiText.res(R.string.export_write_failed)), {}, {}) }
        shotWindows("phone_export_failed_light")
    }

    @Test fun sourceMissing() {
        page {
            it.copy(
                details = null, sourceMissing = true, offline = true, error = UiText.res(R.string.error_source_not_installed),
                sourceName = DEMO,
            )
        }
        shot("phone_M1_missing_dark")
    }

    @Test fun completed() {
        page(Theme.LIGHT) { s ->
            s.copy(
                rows = s.rows.map { it.copy(progress = ChapterProgress(it.key, true, 0u, 20u, 0), isResume = false) },
                details = s.details!!.copy(status = MangaStatus.COMPLETED),
            )
        }
        shot("phone_M1_completed_light")
    }

    @Test fun largeText() {
        RuntimeEnvironment.setFontScale(1.5f)
        page()
        shot("phone_M1_large_dark")
    }

    @Test fun largeSelection() {
        RuntimeEnvironment.setFontScale(1.5f)
        page { s -> s.copy(selected = s.rows.slice(1..7).map { it.key }.toSet()) }
        shot("phone_M4_large_dark")
    }

    @Test fun history() {
        launch(setup = { stock(it) })
        compose.onNodeWithTag("nav_History").performClick()
        shot("phone_H1_dark")
        compose.onAllNodesWithContentDescription("Options for", substring = true)[0].performClick()
        shotWindows("phone_H1_menu_dark")
    }

    @Test fun historyLight() {
        launch(Theme.LIGHT, setup = { core ->
            stock(core, 3)
            val entry = core.history(1, 0).first()
            val chapter = core.call { storedChapters(entry.sourceId, entry.key) }.last()
            core.call { recordProgress(entry.sourceId, entry.key, chapter, 3u, 20u) }
            core.setSettings(core.settings().copy(incognito = true))
        })
        compose.onNodeWithTag("nav_History").performClick()
        shot("phone_H1_light")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class TitleTabletScreenshots : TitleShots() {
    @Test fun inLibrary() { openInApp(); shot("tablet_M1_dark") }
    @Test fun rowsLight() { page(Theme.LIGHT, wide = true); shot("tablet_M1_rows_light") }

    @Test fun selection() {
        page(black = true, wide = true) { s -> s.copy(selected = s.rows.slice(3..6).map { it.key }.toSet()) }
        shot("tablet_M4_black")
    }

    @Test fun history() {
        launch(Theme.LIGHT, setup = { stock(it) })
        compose.onNodeWithTag("nav_History").performClick()
        shot("tablet_H1_light")
    }
}
