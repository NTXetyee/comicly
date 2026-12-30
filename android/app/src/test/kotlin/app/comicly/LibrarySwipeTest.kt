package app.comicly

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onChildAt
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.ui.library.LibraryViewModel
import app.comicly.ui.library.LibraryViewOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Swiping between the library's folders (owner feedback on alpha v0.2). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class LibrarySwipeTest : ScreenshotBase() {
    /** 24 titles; "Reading" holds the even ones, "Plan to Read" one. */
    private fun library(): CoreGateway = launch(Theme.LIGHT, setup = { core ->
        val reading = core.folders().first { it.name == "Reading" }.id
        val plan = core.folders().first { it.name == "Plan to Read" }.id
        (1..2).flatMap { core.browse(DEMO, null, null, emptyList(), it).items }.take(24).forEachIndexed { i, title ->
            core.addToLibrary(DEMO, title.key, listOfNotNull(reading.takeIf { i % 2 == 0 }, plan.takeIf { i == 1 }))
        }
    })

    private val pages get() = compose.onNodeWithTag("library_pages")
    private fun swipeOn() = pages.performTouchInput { swipeLeft() }.also { compose.waitForIdle() }
    private fun swipeBack() = pages.performTouchInput { swipeRight() }.also { compose.waitForIdle() }
    private fun tab(name: String) = compose.onNodeWithContentDescription(name, substring = true)

    private fun assertLineUnder(name: String) {
        val line = compose.onNodeWithTag("library_tab_line", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals("the line is under $name", tab(name).fetchSemanticsNode().boundsInRoot.center.x, line.center.x, 1.5f)
    }

    /** The name of the first title on the page. */
    private fun firstShown(): String = compose.onNodeWithTag("library_grid").onChildAt(0).fetchSemanticsNode()
        .config[SemanticsProperties.ContentDescription].first().substringBefore(',')

    @Test fun `swiping goes from folder to folder and stops at the first and the last`() {
        library()
        tab("All, 24 titles").assertIsSelected()
        swipeBack()
        tab("All, 24 titles").assertIsSelected()
        assertLineUnder("All, 24 titles")
        swipeOn()
        tab("Reading, 12 titles").assertIsSelected()
        assertLineUnder("Reading, 12 titles")
        swipeOn()
        assertLineUnder("Plan to Read, 1 title")
        tab("Plan to Read, 1 title").assertIsSelected()
        shot("phone_L1_swiped_light")
        repeat(10) { swipeOn() }
        // The last tab came into view by itself.
        tab("Weekend").assertIsSelected().assertIsDisplayed()
        swipeBack()
        repeat(10) { swipeBack() }
        tab("All, 24 titles").assertIsSelected().assertIsDisplayed()
    }

    @Test fun `the page follows the finger, and goes back when it is let go early`() {
        library()
        pages.performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(-width * 0.03f, 0f), 30) }
        }
        compose.waitForIdle()
        shot("phone_L1_halfway_light")
        tab("All, 24 titles").assertIsSelected()
        pages.performTouchInput {
            moveBy(Offset(0f, 0f), 300)
            up()
        }
        compose.waitForIdle()
        tab("All, 24 titles").assertIsSelected()
    }

    @Test fun `tapping a tab still opens it, also a far one`() {
        library()
        tab("Plan to Read, 1 title").performClick()
        tab("Plan to Read, 1 title").assertIsSelected()
        tab("Weekend").performScrollTo().performClick()
        tab("Weekend").assertIsSelected()
    }

    @Test fun `each folder keeps its own place`() {
        library()
        val first = hasContentDescription(firstShown(), substring = true)
        compose.onNodeWithTag("library_grid").performScrollToIndex(20)
        assertFalse(compose.onAllNodes(first).fetchSemanticsNodes().isNotEmpty())
        swipeOn()
        assertTrue("another folder starts at its own top", compose.onNodeWithTag("library_grid").onChildAt(0).isDisplayed())
        assertEquals(0f, compose.onNodeWithTag("library_grid").fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value())
        swipeBack()
        assertFalse("and this one is where it was left", compose.onAllNodes(first).fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun `a selection stays in its folder`() {
        library()
        val first = firstShown()
        compose.onNodeWithContentDescription(first, substring = true).performTouchInput { longClick() }
        compose.waitForIdle()
        swipeOn()
        tab("All, 24 titles").assertIsSelected()
        compose.onNodeWithContentDescription(first, substring = true).assertIsSelected()
    }

    @Test
    @Config(qualifiers = "+iw-ldrtl")
    fun `in a right-to-left language the next folder is on the left`() {
        library()
        swipeBack()
        tab("Reading, 12 titles").assertIsSelected()
        assertLineUnder("Reading, 12 titles")
        shot("phone_L1_rtl_light")
        swipeOn()
        tab("All, 24 titles").assertIsSelected()
    }
}

class LibraryPagesTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `every folder is loaded, sorted alike, and a deleted one leads back to the first`() = kotlinx.coroutines.test.runTest {
        val core = testCore(main.dispatcher)
        val own = core.createFolder("Mine").id
        val titles = core.browse(DEMO, null, null, emptyList(), 1).items.take(4)
        titles.forEachIndexed { i, title -> core.addToLibrary(DEMO, title.key, if (i < 2) listOf(own) else emptyList()) }
        val vm = LibraryViewModel(core)
        assertEquals(core.folders().size + 1, vm.state.value.pages.size)
        assertEquals(4, vm.state.value.items.size)
        assertEquals(2, vm.state.value.pages.getValue(own).items.size)

        vm.selectFolder(own)
        assertEquals("without waiting for a load", 2, vm.state.value.items.size)
        vm.setOptions(LibraryViewOptions(reversed = true))
        assertTrue(vm.state.value.pages.values.all { it.options.reversed })

        core.deleteFolder(own)
        assertNull(vm.state.value.selectedFolderId)
        assertNull(vm.state.value.pages[own])
        assertNotNull(vm.state.value.page)
    }
}
