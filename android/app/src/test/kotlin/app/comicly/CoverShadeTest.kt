package app.comicly

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.CoverTitle
import app.comicly.core.LibraryItem
import app.comicly.core.Theme
import app.comicly.ui.common.CoverCard
import app.comicly.ui.library.LibraryCover
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A two-line title on a white cover: the hardest case for the shade behind it. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class CoverShadeTest : ScreenshotBase() {
    private val long = "A very long title that needs two whole lines on its cover"
    private val white = "https://example.org/white.png"

    @Test fun titleReadsOnAWhiteCoverInLists() {
        show(Theme.LIGHT) {
            Column(Modifier.width(120.dp).testTag("cover")) {
                CoverCard(DEMO, long, white, long, onClick = {}, coverTitle = CoverTitle.ON_COVER)
            }
        }
        check("cover-white-list")
    }

    @Test fun titleReadsOnAWhiteCoverInTheLibrary() {
        val item = LibraryItem(1, long, white, DEMO, "k1", 0u, 0u, tracked = false, trackerRemoved = false, needsSource = false)
        show(Theme.LIGHT) {
            Column(Modifier.width(120.dp).testTag("cover")) {
                LibraryCover(item, null, signedIn = false, selecting = false, isSelected = false, actions = emptyList(), onClick = {}, onSelect = {})
            }
        }
        check("cover-white-library")
    }

    /** Beside the text, from the top of its first line down: white on the shade has at least 4.5:1. */
    private fun check(name: String) {
        shot(name)
        val image = capture(compose.onNodeWithTag("cover"))
        val px = compose.density.density
        val x = (4 * px).toInt()
        val top = (image.height - (8 + 2 * 20) * px).toInt()
        // Rounded corners: the last 8 dp are below the text anyway.
        val bottom = (image.height - 8 * px).toInt()
        val worst = (top until bottom).minOf { y -> ColorUtils.calculateContrast(android.graphics.Color.WHITE, image.getPixel(x, y)) }
        println("$name worst contrast $worst")
        assertTrue("$name: $worst", worst >= 4.5)
        // The cover itself stays clear above the shade.
        assertTrue(ColorUtils.calculateLuminance(image.getPixel(x, image.height / 2)) > 0.95)
    }
}
