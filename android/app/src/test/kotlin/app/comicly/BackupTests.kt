package app.comicly

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.comicly.backup.AutomaticBackups
import app.comicly.backup.BackupFolder
import app.comicly.backup.BackupFolderStore
import app.comicly.backup.BackupImport
import app.comicly.backup.ImportStage
import app.comicly.backup.SearchProgress
import app.comicly.backup.isFromAnotherApp
import app.comicly.core.BackupApp
import app.comicly.core.BackupSummary
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.core.ImportResult
import app.comicly.core.UnsourcedTitle
import app.comicly.data.CoreGateway
import app.comicly.tracking.TrackerCalls
import app.comicly.ui.backup.BackupsViewModel
import app.comicly.ui.backup.lines
import app.comicly.ui.backup.sentText
import app.comicly.ui.backup.text
import app.comicly.ui.backup.title
import app.comicly.ui.common.ExportDestination
import app.comicly.ui.common.UiText
import app.comicly.ui.library.TrackerFlag
import app.comicly.ui.library.trackerFlag
import app.comicly.ui.title.TitleViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

private fun folder(): File = Files.createTempDirectory("comicly-backup").toFile()

/** A core with two demo titles in its library, one of them partly read. */
private suspend fun filled(core: CoreGateway): List<Long> = listOf("demo-1", "demo-4").map { key ->
    core.mangaWithChapters(DEMO, key)
    core.addToLibrary(DEMO, key, emptyList())
}.also {
    val chapters = core.call { storedChapters(DEMO, "demo-1") }
    core.call { markRead(DEMO, "demo-1", chapters.takeLast(2).map { it.key }, true) }
}

class BackupImportTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()
    private val dir = folder()

    @After fun clean() {
        dir.deleteRecursively()
    }

    /** The bytes of a backup of [filled]. */
    private suspend fun backup(): ByteArray {
        val core = testCore(main.dispatcher)
        filled(core)
        core.setSettings(core.settings().copy(libraryListView = true))
        val file = File(dir, "a.comicly")
        core.call { createBackup(file.path) }
        return file.readBytes()
    }

    /** A phone without the demo source: the titles of the backup have nowhere to load from. */
    private fun emptyPhone() =
        CoreGateway(Core(CoreConfig(dataDir = folder().path, demoSources = false)).also { claimCoreCallbacks() }, main.dispatcher, autoRefreshLists = false)

    @Test
    fun `a backup is shown first, then imported, and the result stays until it is closed`() = runTest {
        val bytes = backup()
        val core = testCore(main.dispatcher)
        val importer = BackupImport(core, main.dispatcher)
        importer.open { bytes.inputStream() }.join()
        val preview = importer.state.value
        assertEquals(ImportStage.PREVIEW, preview.stage)
        assertEquals(2u, preview.summary!!.titles)
        assertEquals(0, core.libraryCount())
        assertTrue("an empty library takes the settings over", preview.useSettings)

        importer.import().join()
        val done = importer.state.value
        assertEquals(ImportStage.DONE, done.stage)
        assertEquals(2u, done.result!!.added)
        assertEquals(2u, done.result!!.chaptersRead)
        assertEquals(2, core.libraryCount())
        importer.clear()
        assertEquals(ImportStage.NONE, importer.state.value.stage)

        // The same file again: nothing new, and the settings in use stay.
        importer.open { bytes.inputStream() }.join()
        assertEquals(0u, importer.state.value.summary!!.newTitles)
        assertFalse(importer.state.value.useSettings)
        importer.clear()
        assertNull(importer.state.value.summary)
    }

    @Test
    fun `another file, or one that can't be read, says so and can be followed by the right one`() = runTest {
        val importer = BackupImport(testCore(main.dispatcher), main.dispatcher)
        importer.open { "not a backup".byteInputStream() }.join()
        assertEquals(ImportStage.NONE, importer.state.value.stage)
        assertTrue(importer.state.value.error is UiText.Plain)
        importer.open { throw IOException() }.join()
        assertEquals(UiText.res(R.string.backup_cant_open), importer.state.value.error)
        importer.open { null }.join()
        assertEquals(UiText.res(R.string.backup_cant_open), importer.state.value.error)
        importer.open { runBlocking { backup() }.inputStream() }.join()
        assertEquals(ImportStage.PREVIEW, importer.state.value.stage)
        assertNull(importer.state.value.error)
    }

    @Test
    fun `titles without a source are marked, listed, and Resume doesn't open them`() = runTest {
        val bytes = backup()
        val core = emptyPhone()
        val importer = BackupImport(core, main.dispatcher)
        importer.open { bytes.inputStream() }.join()
        importer.import().join()
        assertEquals(2, importer.state.value.result?.needSource.orEmpty().size)
        val items = core.library(null)
        assertTrue(items.all { it.needsSource })
        assertEquals(TrackerFlag.NEEDS_SOURCE, trackerFlag(items.first(), null, signedIn = false))
        assertEquals(2, core.call { titlesWithoutSource() }.size)
        assertFalse(core.canResume(DEMO, "demo-1"))

        importer.findSources().join()
        assertEquals(0, importer.state.value.found)
        assertFalse(importer.state.value.busy)
        importer.forgetFound()
        assertNull(importer.state.value.found)
    }

    /** The file that the core's own test reads: made by Mihon 0.21.3 itself. */
    @Test
    fun `a real Mihon backup comes in, and its titles say they need a source`() = runTest {
        val core = emptyPhone()
        val importer = BackupImport(core, main.dispatcher)
        importer.open { File("../../core/comicly-core/tests/fixtures/mihon-0.21.3.tachibk").inputStream() }.join()
        assertEquals(BackupApp.MIHON, importer.state.value.summary?.app)
        importer.import().join()
        val items = core.library(null)
        assertTrue(items.isNotEmpty())
        assertTrue(items.all { it.needsSource && isFromAnotherApp(it.sourceId) })
        assertFalse(core.canResume(items.first().sourceId, items.first().key))
        val vm = TitleViewModel(core, items.first().sourceId, items.first().key)
        assertTrue(vm.state.value.fromAnotherApp)
        assertTrue(vm.state.value.inLibrary)
    }

    @Test
    fun `a title whose source is here resumes`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        assertTrue(core.canResume(DEMO, "demo-1"))
        assertFalse(core.canResume("mihon:123", "x"))
        assertTrue(isFromAnotherApp("mihon:123"))
        assertTrue(isFromAnotherApp("paperback:Some"))
        assertFalse(isFromAnotherApp(DEMO))
    }
}

class AutomaticBackupsTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()
    private val dir = folder()
    private val store = BackupFolderStore.InMemory()
    private val picked = sortedMapOf<String, ByteArray>()
    private var broken = false

    private val tree = object : BackupFolder {
        override fun names() = picked.keys.toList()
        override fun write(name: String, file: File) {
            if (broken) throw IOException("gone")
            picked[name] = file.readBytes()
        }
        override fun delete(name: String) {
            picked.remove(name)
        }
    }

    private fun backups(core: CoreGateway) = AutomaticBackups(core, dir, store, { tree }, main.dispatcher)

    @After fun clean() {
        dir.deleteRecursively()
    }

    @Test
    fun `the backup stays in the app until a folder is picked, then it is copied there at once`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        val automatic = backups(core)
        automatic.run()
        val written = dir.list()!!.single()
        assertTrue(picked.isEmpty())
        automatic.choose("content://tree", "Documents/Comicly")
        assertEquals(setOf(written), picked.keys)
        assertEquals("Documents/Comicly", store.name)
        assertFalse(store.failed)
    }

    @Test
    fun `the seven newest stay in the folder, and files of the user's own are left alone`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        (1..9).forEach { picked["Comicly automatic backup 2020-01-0$it.comicly"] = ByteArray(1) }
        picked["Comicly backup 2020-01-01.comicly"] = ByteArray(1)
        picked["Holiday.jpg"] = ByteArray(1)
        backups(core).choose("content://tree", "Documents")
        val automatic = picked.keys.filter { it.startsWith("Comicly automatic backup ") }
        assertEquals(AutomaticBackups.KEEP, automatic.size)
        assertFalse("Comicly automatic backup 2020-01-03.comicly" in automatic)
        assertTrue("Comicly automatic backup 2020-01-04.comicly" in automatic)
        assertTrue("Comicly backup 2020-01-01.comicly" in picked && "Holiday.jpg" in picked)
    }

    @Test
    fun `a folder that is gone is reported, loses nothing, and is tried again`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        picked["Comicly automatic backup 2020-01-01.comicly"] = ByteArray(1)
        broken = true
        val automatic = backups(core)
        automatic.choose("content://tree", "Card")
        assertTrue(store.failed)
        assertEquals(1, picked.size)
        broken = false
        automatic.run()
        assertFalse(store.failed)
        assertEquals(2, picked.size)
    }

    @Test
    fun `a new folder gets the library as it is now, and an emptied one is filled again`() = runTest {
        val core = testCore(main.dispatcher)
        core.mangaWithChapters(DEMO, "demo-2")
        core.addToLibrary(DEMO, "demo-2", emptyList())
        val automatic = backups(core)
        automatic.run()
        // Later the same day: the core doesn't write a second one by itself.
        filled(core)
        automatic.run()
        automatic.choose("content://tree", "Documents")
        val file = File(folder(), "copied").apply { writeBytes(picked.values.single()) }
        assertEquals(3u, core.call { readBackup(file.path) }.titles)
        picked.clear()
        automatic.run()
        assertEquals(1, picked.size)
    }

    @Test
    fun `after a reinstall, today's backup in the old folder stays`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        val automatic = backups(core)
        automatic.run()
        val today = dir.list()!!.single()
        picked[today] = "the old library".toByteArray()
        automatic.choose("content://tree", "Documents")
        assertEquals("the old library", picked.getValue(today).decodeToString())
        assertEquals(2, picked.size)
        automatic.run()
        assertEquals("not copied again every hour", 2, picked.size)
    }

    @Test
    fun `switched off, nothing is written or copied`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        core.call { setBackupSettings(backupSettings().copy(automatic = false)) }
        store.uri = "content://tree"
        backups(core).run()
        assertTrue(dir.list()!!.isEmpty())
        assertTrue(picked.isEmpty())
    }

    @Test
    fun `the page saves a backup where the user says, and says when it can't`() = runTest {
        val core = testCore(main.dispatcher)
        filled(core)
        val vm = BackupsViewModel(core, TrackerCalls(core), backups(core), main.dispatcher)
        assertNotNull(vm.state.value.settings)
        assertTrue(vm.suggestedName().endsWith(".comicly"))

        val out = ByteArrayOutputStream()
        vm.save(ExportDestination("Documents/a.comicly", { out }, {}), dir)
        assertEquals("Documents/a.comicly", vm.state.value.savedTo)
        val file = File(dir, "check").apply { writeBytes(out.toByteArray()) }
        assertEquals(2u, core.call { readBackup(file.path) }.titles)

        var removed = 0
        vm.save(ExportDestination("Card/a.comicly", { throw IOException() }, { removed++ }), dir)
        assertNull(vm.state.value.savedTo)
        assertEquals(UiText.res(R.string.backup_cant_save), vm.state.value.saveError)
        assertEquals(1, removed)
        assertEquals("no copies left behind", listOf("check"), dir.list()!!.filter { !it.startsWith("Comicly automatic") })
    }
}

class BackupTextTest : CoreTest() {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val before = Locale.getDefault()

    @Before fun english() = Locale.setDefault(Locale.US)
    @After fun back() = Locale.setDefault(before)

    private fun summary(
        titles: Int, new: Int = titles, folders: Int = 0, read: Int = 0, lists: List<String> = emptyList(),
        adds: List<String> = emptyList(), missing: List<String> = emptyList(), match: Int = 0,
    ) = BackupSummary(BackupApp.MIHON, null, titles.toUInt(), new.toUInt(), folders.toUInt(), read.toUInt(), lists, adds, missing, match.toUInt(), false)

    private fun title(id: Long) = UnsourcedTitle(id, "T$id", "mihon:1", "k$id", "Some source")

    private fun result(added: Int, there: Int = 0, folders: Int = 0, read: Int = 0, matched: Int = 0, need: Int = 0, cancelled: Boolean = false) =
        ImportResult(added.toUInt(), there.toUInt(), folders.toUInt(), read.toUInt(), emptyList(), matched.toUInt(), (1..need).map { title(it.toLong()) }, emptyList(), cancelled)

    @Test
    fun `the preview says what is in the file and what importing does`() {
        assertEquals("Mihon or Tachiyomi backup", summary(1).title(resources))
        assertEquals(listOf("12 titles, 3 folders, 1,240 read chapters."), summary(12, folders = 3, read = 1240).lines(resources, 1))
        assertEquals(listOf("12 titles. 4 of them are in your library already."), summary(12, new = 8).lines(resources, 1))
        assertEquals(listOf("1 title. All of them are in your library already: only their reading is added."), summary(1, new = 0).lines(resources, 1))
        assertEquals(listOf("There are no library titles in it."), summary(0).lines(resources, 1))
        val names = (1..10).map { "S$it" }
        assertEquals("Installs S1, S2, S3, S4, S5, S6, S7, S8 and 2 more.", summary(1, adds = names).lines(resources, 1).last())
        assertTrue(summary(8, missing = listOf("X"), match = 8).lines(resources, 2).last().startsWith("8 titles are from sources you don’t have here: X. Comicly looks for them"))
        assertTrue("You have no sources yet, so it comes in" in summary(1, missing = listOf("X"), match = 1).lines(resources, 0).last())
    }

    @Test
    fun `the result says what happened`() {
        assertEquals(listOf("12 new titles in your library, 4 were there already.", "Added 3 folders, 1 read chapter."), result(12, 4, 3, 1).lines(resources))
        assertEquals(listOf("No new titles in your library, 1 was there already."), result(0, 1).lines(resources))
        assertEquals(listOf("There were no titles to add."), result(0).lines(resources))
        assertEquals(listOf("1 new title in your library.", "1 title found in your sources.", "2 titles still need a source."), result(1, matched = 1, need = 2).lines(resources))
        assertEquals("Imported; the search for sources was stopped", result(1, cancelled = true).title(resources))
        assertEquals("Looking for titles in your sources: 40 of 1,200, 31 found", SearchProgress(40, 1200, 31).text(resources))
    }

    @Test
    fun `after sending, what is left is explained`() {
        assertEquals("4 titles sent.", sentText(resources, 4, 0, "AniList"))
        assertTrue(sentText(resources, 1, 1, "AniList").startsWith("1 title sent. Comicly isn’t sure which title on AniList this one is"))
        assertTrue(sentText(resources, 0, 2, "AniList").startsWith("Comicly isn’t sure which titles on AniList these are"))
    }
}
