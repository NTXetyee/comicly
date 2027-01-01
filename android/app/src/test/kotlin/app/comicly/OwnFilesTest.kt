package app.comicly

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Theme
import app.comicly.files.OWN_FILES
import app.comicly.files.OwnFiles
import app.comicly.files.OwnPages
import app.comicly.files.PickedFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun picture(color: Int): ByteArray = ByteArrayOutputStream().also {
    Bitmap.createBitmap(200, 300, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }.compress(Bitmap.CompressFormat.PNG, 100, it)
}.toByteArray()

private fun comic(vararg pages: ByteArray): ByteArray = ByteArrayOutputStream().also { out ->
    ZipOutputStream(out).use { zip -> pages.forEachIndexed { i, page -> zip.putNextEntry(ZipEntry("$i.png")); zip.write(page); zip.closeEntry() } }
}.toByteArray()

private fun picked(name: String, bytes: ByteArray) = PickedFile(name, bytes.size.toLong()) { ByteArrayInputStream(bytes) }

class OwnFilesTest : CoreTest() {
    private val dir: File = Files.createTempDirectory("own").toFile().apply { deleteOnExit() }
    private val core = testCore()
    private val files = OwnFiles(core, dir, Dispatchers.Unconfined)
    private fun copies() = dir.walk().filter { it.isFile }.map { it.name }.sorted().toList()

    @Test
    fun `files become a title, are read from the copy, and the copy goes with the title`() = runBlocking {
        val red = picture(0xFFFF0000.toInt())
        val folder = core.createFolder("Paper").id
        files.add(listOf(picked("Tide c001.cbz", comic(red, red)), picked("Tide c002.cbz", comic(red))), listOf(folder))
        val result = files.state.value.result!!
        assertEquals(1u to 2u, result.newTitles to result.added)
        assertEquals(listOf("Tide c001.cbz", "Tide c002.cbz"), copies())
        val title = core.library(folder).single()
        assertEquals(OWN_FILES, title.sourceId)
        assertTrue(core.canResume(title.sourceId, title.key))
        val first = core.mangaWithChapters(OWN_FILES, title.key).chapters.last()
        val page = core.call { pages(OWN_FILES, title.key, first) }.first()
        assertTrue(OwnPages.has(page.url!!))
        val shown = testPages().get(page)
        assertTrue(shown.readBytes().contentEquals(red))

        // Once more: known, and no second copy.
        files.add(listOf(picked("Tide c001.cbz", comic(red, red))), emptyList())
        assertEquals(1u, files.state.value.result!!.known)
        assertEquals(2, copies().size)

        core.removeFromLibrary(title.titleId)
        files.sweep()
        assertTrue(copies().isEmpty())
    }

    @Test
    fun `two files of one name both stay, and what can't be read isn't kept`() = runBlocking {
        val one = comic(picture(1))
        files.add(listOf(picked("Chapter 1.cbz", one)), emptyList())
        files.add(listOf(picked("Chapter 1.cbz", comic(picture(1), picture(2)))), emptyList())
        assertEquals(listOf("Chapter 1.cbz", "Chapter 1.cbz"), copies())

        files.add(listOf(picked("broken.cbz", byteArrayOf(1, 2, 3)), picked("film.mp4", byteArrayOf(1)), picked("../../out.cbz", one)), emptyList())
        val result = files.state.value.result!!
        assertEquals(listOf("broken.cbz", "film.mp4"), result.problems.map { it.name }.sorted())
        assertFalse(copies().any { it.startsWith("broken") || it.startsWith("film") })
        assertTrue("nothing leaves the folder", dir.walk().filter { it.isFile }.all { it.canonicalPath.startsWith(dir.canonicalPath) })
        assertNull(dir.parentFile!!.listFiles()!!.firstOrNull { it.name == "out.cbz" })
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class OwnFilesScreenshots : ScreenshotBase() {
    private fun add(core: app.comicly.data.CoreGateway, vararg files: PickedFile) {
        OwnFiles.of(ApplicationProvider.getApplicationContext(), core).add(files.toList(), emptyList())
        compose.waitUntil(10_000) { !OwnFiles.of(ApplicationProvider.getApplicationContext(), core).state.value.busy }
        compose.waitForIdle()
    }

    @Test fun `one title opens its page, without what makes no sense for a file`() {
        val core = launch()
        compose.onNodeWithTag("add_files").assertIsDisplayed()
        add(core, picked("Tide c001.cbz", comic(picture(0xFF884422.toInt()))), picked("Tide c002.cbz", comic(picture(0xFF224488.toInt()))))
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("Your files")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        shot("phone_M1_own_files")
        compose.onNodeWithTag("title_menu").performClick()
        compose.onNodeWithText("Change source").assertDoesNotExist()
        compose.onNodeWithText("Download all").assertDoesNotExist()
        compose.onNodeWithText("Remove from library").performClick()
        compose.waitForIdle()
        shotTop("phone_own_files_remove")
    }

    @Test fun `what wasn't added is listed with the reason`() {
        val core = launch(Theme.LIGHT)
        add(core, picked("holiday.mp4", byteArrayOf(1)), picked("Night.cbz", byteArrayOf(1, 2, 3)))
        compose.waitUntil(5_000) { compose.onAllNodes(hasText("2 files weren’t added")).fetchSemanticsNodes().isNotEmpty() }
        shotTop("phone_own_files_problems_light")
        compose.onNodeWithText("Close").performClick()
        assertTrue(compose.onAllNodes(hasContentDescription("Add files…")).fetchSemanticsNodes().isNotEmpty())
    }
}
