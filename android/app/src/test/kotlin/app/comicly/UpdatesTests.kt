package app.comicly

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.core.LibraryRefreshResult
import app.comicly.data.CoreGateway
import app.comicly.library.LibraryRefresher
import app.comicly.library.RefreshStatus
import app.comicly.library.notificationText
import app.comicly.library.postNewChapters
import app.comicly.library.text
import app.comicly.ui.common.UiText
import app.comicly.ui.updates.UpdatesViewModel
import app.comicly.ui.updates.id
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * A core on disk, so a test can make chapters "new" for the next refresh. Change the file once per
 * core: Robolectric's SQLite and the core's own don't see each other's locks.
 */
class DiskCore(private val dispatcher: CoroutineDispatcher) {
    private val dir: File = Files.createTempDirectory("comicly-updates").toFile()
    private var core = Core(CoreConfig(dataDir = dir.absolutePath, demoSources = true)).also { claimCoreCallbacks() }

    /** Another one after [addWithUnreleased]. */
    var gateway = CoreGateway(core, dispatcher, autoRefreshLists = false)
        private set

    /** Adds an ongoing demo title and forgets its [fresh] newest chapters, as if they weren't out yet. */
    suspend fun addWithUnreleased(key: String, fresh: Int): Long {
        val id = gateway.addToLibrary(DEMO, key, emptyList())
        // The first refresh stores the chapters without calling them new.
        gateway.call { refreshLibrary() }
        val newest = gateway.call { storedChapters(DEMO, key) }.take(fresh)
        // Closed meanwhile: two SQLite libraries in one process break each other's locks on the file.
        core.close()
        SQLiteDatabase.openDatabase(File(dir, "comicly.db").path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            newest.forEach { db.execSQL("DELETE FROM chapter WHERE title_id = ? AND key = ?", arrayOf<Any>(id, it.key)) }
        }
        core = Core(CoreConfig(dataDir = dir.absolutePath, demoSources = true)).also { claimCoreCallbacks() }
        gateway = CoreGateway(core, dispatcher, autoRefreshLists = false)
        return id
    }
}

private fun result(found: Int, vararg titles: String, checked: Int = 3, skipped: Int = 0, failed: Int = 0) =
    LibraryRefreshResult(checked.toUInt(), skipped.toUInt(), failed.toUInt(), found.toUInt(), titles.toList())

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class RefreshTextTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources

    private fun status(result: LibraryRefreshResult) = RefreshStatus.Checked(result, 0).text(resources)

    @Test
    fun `status says what happened`() {
        assertTrue(status(result(3, "A"))!!.matches(Regex("Checked 3 titles at .+: 3 new chapters\\.")))
        assertTrue(status(result(0, checked = 1))!!.matches(Regex("Checked 1 title at .+: no new chapters\\.")))
        assertTrue(status(result(1, "A", failed = 2))!!.endsWith("1 new chapter. 2 titles couldn’t be checked."))
        assertTrue(status(result(0, checked = 0, skipped = 4))!!.endsWith("Settings › Library skips every title."))
        assertNull(status(result(0, checked = 0)))
    }

    @Test
    fun `notification names one or two titles, then counts the rest`() {
        assertEquals("1 new chapter of X.", notificationText(resources, result(1, "X")))
        assertEquals("5 new chapters of A and B.", notificationText(resources, result(5, "A", "B")))
        assertEquals("7 new chapters of A and 2 more.", notificationText(resources, result(7, "A", "B", "C")))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class NewChaptersNotificationTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val posted get() = shadowOf(app.getSystemService(NotificationManager::class.java)).allNotifications

    @Test
    fun `posted only with the permission, and its tap asks for Updates`() {
        postNewChapters(app, result(1, "X"))
        assertTrue(posted.isEmpty())
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        postNewChapters(app, result(1, "X"))
        val notification = posted.single()
        assertEquals("1 new chapter of X.", notification.extras.getString(Notification.EXTRA_TEXT))
        assertEquals("app.comicly.OPEN_UPDATES", shadowOf(notification.contentIntent).savedIntent.action)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class LibraryRefresherTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `one refresh at a time, with the tracker pull`() = runTest {
        val refresher = LibraryRefresher(testCore(main.dispatcher))
        val gate = CompletableDeferred<Unit>()
        val pulls = mutableListOf<Boolean>()
        refresher.trackerPull = {
            pulls += it
            gate.await()
        }
        val first = refresher.refresh()
        assertTrue(refresher.state.value.running)
        refresher.refresh()
        gate.complete(Unit)
        first.join()
        assertEquals(listOf(true), pulls)
        assertTrue(!refresher.state.value.running)
    }

    @Test
    fun `automatic refresh waits for an unmetered network, pull to refresh doesn't`() = runTest {
        val core = testCore(main.dispatcher)
        core.setSettings(core.settings().copy(refreshWifiOnly = true))
        val refresher = LibraryRefresher(core)
        refresher.networkAllowed = { false }
        val pulls = mutableListOf<Boolean>()
        refresher.trackerPull = { pulls += it }
        refresher.refresh(automatic = true).join()
        assertEquals(RefreshStatus.Metered, refresher.state.value.status)
        refresher.refresh().join()
        assertTrue(refresher.state.value.status is RefreshStatus.Checked)
        assertEquals(listOf(false, true), pulls)
    }

    /** How many notifications one refresh that finds new chapters posts. */
    private suspend fun notifications(inFront: Boolean, automatic: Boolean, enabled: Boolean = true): Int {
        val disk = DiskCore(main.dispatcher)
        disk.addWithUnreleased("demo-4", 2)
        val core = disk.gateway
        core.setSettings(core.settings().copy(notifyNewChapters = enabled))
        val refresher = LibraryRefresher(core)
        var notified = 0
        refresher.notify = { notified++ }
        refresher.appInFront = { inFront }
        refresher.refresh(automatic).join()
        assertEquals(2u, (refresher.state.value.status as RefreshStatus.Checked).result.newChapters)
        return notified
    }

    @Test
    fun `new chapters notify unless the user is looking or turned it off`() = runTest {
        assertEquals(0, notifications(inFront = true, automatic = false))
        assertEquals(1, notifications(inFront = false, automatic = false))
        assertEquals(1, notifications(inFront = true, automatic = true))
        assertEquals(0, notifications(inFront = false, automatic = true, enabled = false))
    }

    @Test
    fun `updates list, pages, marks and downloads`() = runTest {
        val disk = DiskCore(main.dispatcher)
        disk.addWithUnreleased("demo-4", 3)
        val core = disk.gateway
        val vm = UpdatesViewModel(core, pageSize = 2)
        assertTrue(vm.state.value.items.isEmpty())
        core.call { refreshLibrary() }
        assertEquals(2, vm.state.value.items.size)
        assertTrue(vm.state.value.hasMore)
        vm.loadMore()
        assertEquals(3, vm.state.value.items.size)
        assertTrue(!vm.state.value.hasMore)

        val first = vm.state.value.items.first()
        vm.toggle(first.id)
        vm.setRead(vm.state.value.selectedItems, true)
        assertTrue(!vm.state.value.selecting)
        assertTrue(vm.state.value.items.first { it.id == first.id }.read)
        assertEquals(UiText.plural(R.plurals.result_chapters_read, 1), vm.state.value.message)

        val other = vm.state.value.items.last()
        assertTrue(vm.state.value.canDownload(other))
        vm.download(listOf(other))
        val now = vm.state.value.items.first { it.id == other.id }
        assertTrue(!vm.state.value.canDownload(now))
    }
}
