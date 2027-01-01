package app.comicly

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.appupdate.AppUpdateState
import app.comicly.appupdate.AppUpdates
import app.comicly.appupdate.UpdateSource
import app.comicly.appupdate.UpdateStep
import app.comicly.appupdate.installIntent
import app.comicly.core.AppUpdate
import app.comicly.ui.common.UiText
import app.comicly.ui.settings.UpdateSettings
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val two = AppUpdate("2.0", "https://x/2.0", "comicly-arm64-v8a.apk", "https://x/file", 17_917_059uL, "ab")

private class FakeSource : UpdateSource {
    var newest: AppUpdate? = two
    var fails: Exception? = null
    var downloads = 0
    override suspend fun find(asked: Boolean): AppUpdate? { fails?.let { throw it }; return newest }
    override suspend fun download(update: AppUpdate, folder: File): File {
        fails?.let { throw it }
        downloads++
        folder.mkdirs()
        return File(folder, update.fileName).apply { writeText(update.version) }
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class AppUpdatesTest {
    private val source = FakeSource()
    private val folder = File(Files.createTempDirectory("update").toFile(), "update")
    private var metered = false
    private var fits = true
    private var backups = 0
    private fun updates(supported: Boolean = true) =
        AppUpdates(source, folder, supported, { metered }, { fits }, { backups++ }, Dispatchers.Unconfined)

    @Test
    fun `a new version is downloaded by itself, and installing it makes a backup first`() = runBlocking {
        val updates = updates()
        updates.look(asked = false)
        val ready = updates.state.value
        assertEquals(two, ready.update)
        assertEquals(UpdateStep.Idle, ready.step)
        assertEquals("2.0", ready.file!!.readText())
        assertEquals(0, backups)
        updates.look(asked = false)
        assertEquals("not again", 1, source.downloads)
        assertEquals(ready.file, updates.prepare())
        assertEquals(1, backups)

        // The next version takes its place.
        source.newest = two.copy(version = "2.1")
        updates.look(asked = false)
        assertEquals("2.1", updates.state.value.file!!.readText())
        // The system cleared the file: fetched again when it is needed.
        updates.state.value.file!!.delete()
        assertEquals("2.1", updates.prepare()!!.readText())

        // Installed, or taken back: nothing is left behind.
        source.newest = null
        updates.look(asked = false)
        assertNull(updates.state.value.update)
        assertFalse(updates.state.value.upToDate)
        assertFalse(folder.exists())
    }

    @Test
    fun `on mobile data only the tap downloads`() = runBlocking {
        metered = true
        val updates = updates()
        updates.look(asked = false)
        assertEquals(two, updates.state.value.update)
        assertNull(updates.state.value.file)
        assertEquals(0, source.downloads)
        assertNotNull(updates.prepare())
        assertEquals(1, source.downloads)
    }

    @Test
    fun `failures are only said to who asked`() = runBlocking {
        val updates = updates()
        source.fails = IOException("offline")
        updates.look(asked = false)
        assertEquals(AppUpdateState(), updates.state.value)
        updates.look(asked = true)
        assertEquals(UiText.res(R.string.update_no_answer), updates.state.value.error)

        source.fails = null
        metered = true
        updates.look(asked = true)
        assertNull(updates.state.value.error)
        source.fails = IOException("offline")
        assertNull(updates.prepare())
        assertEquals(UiText.res(R.string.update_no_download), updates.state.value.error)
        assertEquals("still offered", two, updates.state.value.update)
        assertEquals(0, backups)

        source.fails = null
        source.newest = null
        updates.look(asked = true)
        assertTrue(updates.state.value.upToDate)
    }

    @Test
    fun `a file that Android would refuse is never offered`() = runBlocking {
        fits = false
        val updates = updates()
        updates.look(asked = false)
        assertNull(updates.state.value.update)
        assertNull(updates.state.value.error)
        assertFalse(File(folder, two.fileName).exists())
    }

    @Test
    fun `test builds don't look`() = runBlocking {
        val updates = updates(supported = false)
        updates.look(asked = true)
        assertNull(updates.state.value.update)
        assertFalse(updates.state.value.upToDate)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class AppUpdateScreenshots : ScreenshotBase() {
    private val file = File("comicly.apk")

    private fun all() = show {
        Column {
            listOf(
                AppUpdateState(),
                AppUpdateState(upToDate = true),
                AppUpdateState(error = UiText.res(R.string.update_no_answer)),
                AppUpdateState(update = two, file = file),
                AppUpdateState(update = two),
            ).forEach { UpdateSettings(it, automatic = true, onLook = {}, onInstall = {}, onAutomatic = {}, allowed = true) }
        }
    }

    @Test
    fun about() {
        all()
        compose.onNodeWithText("Ready to install. Your library stays.").assertExists()
        compose.onNodeWithText("Downloads 17 MB first").assertExists()
        shot("phone_T15_updates_dark")
    }

    @Test
    @Config(qualifiers = "+tr")
    fun aboutInTurkish() {
        all()
        shot("phone_T15_updates_tr")
    }

    @Test
    fun `the row installs, and waits while it downloads`() {
        var taps = 0
        show { UpdateSettings(AppUpdateState(update = two, file = file), true, {}, { taps++ }, {}) }
        compose.onNodeWithText("Update to v2.0").performClick()
        assertEquals(1, taps)
    }

    @Test
    fun `without Android's permission the row says what comes first`() {
        show { UpdateSettings(AppUpdateState(update = two, file = file), true, {}, {}, {}, allowed = false) }
        compose.onNodeWithText("First allow Comicly to install apps, then come back").assertExists()
    }

    @Test
    fun `nothing to tap while it downloads`() {
        show { UpdateSettings(AppUpdateState(update = two, step = UpdateStep.Downloading), true, {}, {}, {}) }
        compose.onNodeWithTag("app_update").assertIsNotEnabled()
    }

    @Test
    fun `the installer may read the file and nothing else`() {
        // FileProvider compares paths with "/" only: runs on GitHub, not on a Windows PC.
        assumeTrue(File.separatorChar == '/')
        val context = ApplicationProvider.getApplicationContext<Application>()
        val update = File(context.filesDir, "update/comicly-arm64-v8a.apk").apply { parentFile!!.mkdirs(); writeText("x") }
        assertEquals("application/vnd.android.package-archive", installIntent(context, update).type)
        assertTrue(runCatching { installIntent(context, File(context.filesDir, "comicly.db")) }.isFailure)
    }
}
