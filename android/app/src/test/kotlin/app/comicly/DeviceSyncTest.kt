package app.comicly

import android.app.Application
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.core.CoreException
import app.comicly.core.DeviceSyncResult
import app.comicly.core.SyncedDevice
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.devicesync.DeviceSync
import app.comicly.devicesync.DeviceSyncActions
import app.comicly.devicesync.DeviceSyncContent
import app.comicly.devicesync.DeviceSyncState
import app.comicly.devicesync.DeviceSyncStore
import app.comicly.devicesync.GoogleAccount
import app.comicly.devicesync.GoogleDrive
import app.comicly.devicesync.SharedFile
import app.comicly.devicesync.SharedFolder
import app.comicly.devicesync.brought
import app.comicly.ui.common.UiText
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun temp(name: String): File = Files.createTempDirectory(name).toFile().apply { deleteOnExit() }

/** A cloud's folder: what devices share, and how it can fail. */
private class Cloud : SharedFolder {
    val dir = temp("cloud")
    var fails: Exception? = null
    var writes = 0
    private fun at(sub: String?) = if (sub == null) dir else File(dir, sub)
    private fun check() { fails?.let { throw it } }
    override fun list(sub: String?): List<SharedFile> {
        check()
        return at(sub).listFiles().orEmpty().filter { it.isFile }.map { SharedFile(it.name, it.length(), it.lastModified()) }
    }
    override fun read(sub: String?, name: String, to: File) { check(); File(at(sub), name).copyTo(to, overwrite = true) }
    override fun write(sub: String?, name: String, from: File) { check(); writes++; at(sub).mkdirs(); from.copyTo(File(at(sub), name), overwrite = true) }
    override fun delete(name: String) { check(); File(dir, name).delete() }
    fun files() = dir.listFiles().orEmpty().filter { it.isFile }.map { it.name }.sorted()
}

/** Google, as far as the phone sees it. */
private class FakeGoogle(override val available: Boolean = true) : GoogleDrive {
    var account: GoogleAccount? = null
    var token: String? = null
    var restores = 0
    override suspend fun account() = account
    override suspend fun signInUrl(redirect: String) = "https://google/?redirect=$redirect"
    override suspend fun finish(answer: String, deviceName: String) {
        if ("error=" in answer) throw CoreException.Backup("Google Drive wasn't connected: Comicly wasn't allowed to use it")
        account = GoogleAccount("reader@example.com")
        token = answer.substringAfter("code=")
    }
    override suspend fun restore() { restores++ }
    override suspend fun forget() { account = null; token = null }
}

private class Device(name: String, cloud: Cloud, val google: FakeGoogle = FakeGoogle()) {
    val core = CoreGateway(Core(CoreConfig(dataDir = temp(name).path, demoSources = true)).also { claimCoreCallbacks() }, Dispatchers.Unconfined, autoRefreshLists = false)
    val store = DeviceSyncStore.InMemory()
    val sync = DeviceSync(core, File(temp("$name-files"), "device-sync"), store, { cloud }, name, google, Dispatchers.Unconfined)
    suspend fun titles() = core.library(null).map { it.name }.toSet()
    suspend fun add(index: Int): String = core.browse(DEMO, null, null, emptyList(), 1).items[index].let { core.addToLibrary(DEMO, it.key, emptyList()); it.title }
}

class DeviceSyncTest : CoreTest() {
    private val cloud = Cloud()

    @Test
    fun `two devices end up with one library, and what one removes the other loses`() = runBlocking {
        val phone = Device("Phone", cloud)
        val tablet = Device("Tablet", cloud)
        val a = phone.add(0)
        val b = tablet.add(1)
        assertTrue(phone.sync.turnOn("tree", "Drive › Comics"))
        phone.sync.sync()
        assertEquals("only this device's file", 1, cloud.files().size)
        assertTrue(tablet.sync.turnOn("tree", "Comics"))
        tablet.sync.sync()
        assertEquals(setOf(a, b), tablet.titles())
        assertEquals(1u, tablet.sync.state.value.result!!.titlesAdded)
        assertEquals(listOf("Phone"), tablet.sync.state.value.others.map { it.name })
        phone.sync.sync()
        assertEquals(setOf(a, b), phone.titles())
        assertEquals("Drive › Comics", phone.sync.state.value.folder)

        // Reading goes along.
        val title = phone.core.library(null).first { it.name == a }
        val chapter = phone.core.mangaWithChapters(DEMO, title.key).chapters.last()
        phone.core.call { recordProgress(DEMO, title.key, chapter, 4u, 10u) }
        Thread.sleep(1100)
        phone.sync.sync()
        tablet.sync.sync()
        assertEquals(4u, tablet.core.call { chapterProgress(DEMO, title.key) }.first { it.chapterKey == chapter.key }.page)

        Thread.sleep(1100)
        tablet.core.removeFromLibrary(tablet.core.library(null).first { it.name == a }.titleId)
        tablet.sync.sync()
        phone.sync.sync()
        assertEquals(setOf(b), phone.titles())
    }

    /** What the browser does once the reader has answered Google. */
    private fun browser(url: String, query: String): String =
        (URL(url.substringAfter("redirect=") + query).openConnection() as HttpURLConnection).run { if (responseCode == 200) inputStream.reader().readText() else "$responseCode" }

    @Test
    fun `signing in to Google turns syncing on, and takes over from a folder`() = runBlocking {
        val phone = Device("Phone", cloud)
        phone.add(0)
        phone.sync.turnOn("tree", "Comics")
        phone.sync.sync()
        assertEquals(1, cloud.files().size)

        // Said no: the folder goes on.
        assertFalse(phone.sync.signIn("Done") { url -> thread { browser(url, "?error=access_denied") } })
        assertNotNull(phone.sync.state.value.error)
        assertEquals("Comics", phone.sync.state.value.folder)
        assertEquals(1, cloud.files().size)

        val page = CompletableFuture<String>()
        val spare = CompletableFuture<String>()
        assertTrue(
            phone.sync.signIn("Done <b>") { url ->
                assertTrue(phone.sync.state.value.signingIn)
                thread {
                    spare.complete(browser(url, "favicon.ico"))
                    page.complete(browser(url, "?state=s&code=abc"))
                }
            },
        )
        assertEquals("404", spare.get())
        assertEquals("abc", phone.google.token)
        val state = phone.sync.state.value
        assertEquals(GoogleAccount("reader@example.com"), state.google)
        assertNull(state.folder)
        assertNull(state.error)
        assertFalse(state.signingIn)
        assertTrue(state.on && phone.sync.throughGoogle)
        assertEquals("gone from the folder", 0, cloud.files().size)
        assertEquals(1, phone.titles().size)
        assertTrue("Done &lt;b&gt;" in page.get(5, TimeUnit.SECONDS))

        phone.sync.turnOff()
        assertFalse(phone.sync.state.value.on)
        assertNull(phone.google.token)
        assertEquals(1, phone.titles().size)
    }

    @Test
    fun `the stored sign-in is handed over once, before the first round`() = runBlocking {
        val phone = Device("Phone", cloud)
        phone.sync.sync()
        assertEquals(0, phone.google.restores)
        phone.store.google = true
        phone.google.account = GoogleAccount("reader@example.com", signInAgain = true)
        phone.sync.sync()
        phone.sync.sync()
        assertEquals(1, phone.google.restores)
        assertTrue(phone.sync.state.value.google!!.signInAgain)
    }

    @Test
    fun `nothing new writes nothing, and a file that vanished from the folder comes back`() = runBlocking {
        val phone = Device("Phone", cloud)
        phone.add(0)
        phone.sync.turnOn("tree", "Comics")
        phone.sync.sync()
        val before = cloud.writes
        phone.sync.sync()
        assertEquals(before, cloud.writes)
        cloud.dir.listFiles()!!.forEach { it.delete() }
        phone.sync.sync()
        assertEquals(1, cloud.files().size)
    }

    @Test
    fun `a folder that can't be reached loses nothing and says so`() = runBlocking {
        val phone = Device("Phone", cloud)
        val tablet = Device("Tablet", cloud)
        val a = phone.add(0)
        tablet.add(1)
        listOf(phone, tablet, phone).forEach { if (!it.sync.isOn) it.sync.turnOn("tree", "Comics"); it.sync.sync() }
        cloud.fails = IOException("offline")
        phone.add(2)
        phone.sync.sync()
        assertEquals(UiText.res(R.string.devsync_folder_away), phone.sync.state.value.error)
        assertEquals(3, phone.titles().size)
        cloud.fails = FileNotFoundException("gone")
        phone.sync.sync()
        assertEquals(UiText.res(R.string.devsync_folder_gone), phone.sync.state.value.error)
        cloud.fails = null
        phone.sync.sync()
        assertNull(phone.sync.state.value.error)
        tablet.sync.sync()
        assertEquals(3, tablet.titles().size)
        assertTrue(a in tablet.titles())
    }

    @Test
    fun `turning it off takes this device's file away and keeps the library`() = runBlocking {
        val phone = Device("Phone", cloud)
        val tablet = Device("Tablet", cloud)
        phone.add(0)
        tablet.add(1)
        listOf(phone, tablet, phone).forEach { if (!it.sync.isOn) it.sync.turnOn("tree", "Comics"); it.sync.sync() }
        assertEquals(2, cloud.files().size)
        phone.sync.turnOff()
        assertFalse(phone.sync.state.value.on)
        assertEquals(1, cloud.files().size)
        assertEquals(2, phone.titles().size)
        phone.sync.sync()
        assertEquals("off means off", 1, cloud.files().size)
        tablet.sync.sync()
        assertTrue(tablet.sync.state.value.others.isEmpty())
        // And on again, under another name: nothing doubles, nothing goes.
        phone.sync.turnOn("tree", "Comics")
        phone.sync.rename("  My phone ")
        phone.sync.sync()
        tablet.sync.sync()
        assertEquals(2, phone.titles().size)
        assertEquals(2, tablet.titles().size)
        assertEquals(listOf("My phone"), tablet.sync.state.value.others.map { it.name })
    }

    @Test
    fun `half a file is left for the next round`() = runBlocking {
        val phone = Device("Phone", cloud)
        val tablet = Device("Tablet", cloud)
        val a = phone.add(0)
        phone.sync.turnOn("tree", "Comics")
        phone.sync.sync()
        val file = cloud.dir.listFiles()!!.single()
        val whole = file.readBytes()
        file.writeBytes(whole.copyOf(whole.size / 2))
        tablet.sync.turnOn("tree", "Comics")
        tablet.sync.sync()
        assertTrue(tablet.titles().isEmpty())
        file.writeBytes(whole)
        file.setLastModified(file.lastModified() + 2000)
        tablet.sync.sync()
        assertEquals(setOf(a), tablet.titles())
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class DeviceSyncScreenshots : ScreenshotBase() {
    private val at = System.currentTimeMillis() / 1000
    private val on = DeviceSyncState(
        loaded = true, folder = "Drive › Comics", deviceName = "Galaxy S24 Ultra", lastAt = at,
        result = DeviceSyncResult(3u, 1u, 2u, listOf("A"), emptyList()), others = listOf(SyncedDevice("DESKTOP", at - 90_000), SyncedDevice("", at)),
    )

    @Test fun google() {
        show { DeviceSyncContent(on.copy(folder = null, google = GoogleAccount("reader@example.com")), {}, DeviceSyncActions()) }
        shot("phone_T14_google_dark")
    }

    @Test
    @Config(qualifiers = "+tr")
    fun googleAgain() {
        show {
            DeviceSyncContent(on.copy(folder = null, google = GoogleAccount("reader@example.com", signInAgain = true), others = emptyList()), {}, DeviceSyncActions())
        }
        shot("phone_T14_google_again_tr")
    }

    @Test fun `without Google's client only the folder is offered`() {
        show { DeviceSyncContent(DeviceSyncState(loaded = true), {}, DeviceSyncActions()) }
        compose.onNodeWithTag("devsync_google").assertDoesNotExist()
        compose.onNodeWithTag("devsync_pick").assertExists()
    }

    @Test fun off() {
        show { DeviceSyncContent(DeviceSyncState(loaded = true, googleOffered = true), {}, DeviceSyncActions()) }
        shot("phone_T14_off_dark")
    }

    @Test fun on() {
        // Renaming is tried on a device: under Robolectric a text field in a window never idles.
        show(Theme.LIGHT) { DeviceSyncContent(on, {}, DeviceSyncActions()) }
        shot("phone_T14_on_light")
    }

    @Test
    @Config(qualifiers = "+tr")
    fun trouble() {
        val res = ApplicationProvider.getApplicationContext<Application>().resources
        assertNotNull(brought(res, on.result!!))
        show {
            DeviceSyncContent(
                on.copy(result = null, error = UiText.res(R.string.devsync_folder_away), others = emptyList()), {}, DeviceSyncActions(),
            )
        }
        shot("phone_T14_error_tr")
    }
}
