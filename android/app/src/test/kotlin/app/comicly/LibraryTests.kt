package app.comicly

import app.comicly.core.LibraryItem
import app.comicly.data.CoreGateway
import app.comicly.ui.library.LibraryPrefs
import app.comicly.ui.library.LibrarySort
import app.comicly.ui.library.LibraryViewModel
import app.comicly.ui.library.LibraryViewOptions
import app.comicly.ui.library.Membership
import app.comicly.ui.common.UiText
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private fun item(id: Long, name: String, unread: Int = 0, downloaded: Int = 0) =
    LibraryItem(id, name, null, DEMO, "k$id", unread.toUInt(), downloaded.toUInt(), tracked = false, trackerRemoved = false, needsSource = false)

class LibraryViewOptionsTest {
    private val items = listOf(item(1, "beta", unread = 2), item(2, "Alpha", unread = 5, downloaded = 1), item(3, "Gamma"))

    private fun names(options: LibraryViewOptions, rank: Map<Long, Int> = emptyMap()) = options.apply(items, rank).map { it.name }

    @Test
    fun `last read first, never read after by name`() {
        assertEquals(listOf("Gamma", "Alpha", "beta"), names(LibraryViewOptions(), mapOf(3L to 0)))
    }

    @Test
    fun `title, unread and reversed`() {
        assertEquals(listOf("Alpha", "beta", "Gamma"), names(LibraryViewOptions(LibrarySort.TITLE)))
        assertEquals(listOf("Alpha", "beta", "Gamma"), names(LibraryViewOptions(LibrarySort.UNREAD_COUNT)))
        assertEquals(listOf("Gamma", "beta", "Alpha"), names(LibraryViewOptions(LibrarySort.TITLE, reversed = true)))
    }

    @Test
    fun filters() {
        assertEquals(listOf("Alpha", "beta"), names(LibraryViewOptions(LibrarySort.TITLE, onlyUnread = true)))
        assertEquals(listOf("Alpha"), names(LibraryViewOptions(onlyDownloaded = true)))
        assertEquals(2, LibraryViewOptions(onlyUnread = true, onlyDownloaded = true).filterCount)
    }
}

/** Three demo titles in the library with their chapters stored; nothing read. */
private suspend fun stock(core: CoreGateway): List<Long> =
    core.browse(DEMO, null, null, emptyList(), 1).items.take(3).map {
        core.mangaWithChapters(DEMO, it.key)
        core.addToLibrary(DEMO, it.key, emptyList())
    }

class LibrarySelectionTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `filter with no matches says so and clears`() = runTest {
        val core = testCore(main.dispatcher)
        stock(core)
        val prefs = LibraryPrefs.InMemory()
        val vm = LibraryViewModel(core, prefs)
        vm.setOptions(LibraryViewOptions(onlyDownloaded = true))
        assertTrue(vm.state.value.nothingMatches)
        assertFalse(vm.state.value.libraryEmpty)
        // The choice is kept for the next visit.
        assertTrue(LibraryViewModel(core, prefs).state.value.options.onlyDownloaded)
        vm.clearFilters()
        assertEquals(3, vm.state.value.items.size)
    }

    @Test
    fun `only the actions that apply are offered`() = runTest {
        val core = testCore(main.dispatcher)
        val ids = stock(core)
        val vm = LibraryViewModel(core)
        vm.toggle(ids[0])
        assertTrue(vm.state.value.actions.markRead)
        assertFalse(vm.state.value.actions.markUnread)
        assertTrue(vm.state.value.actions.download)
        vm.markRead()
        assertFalse(vm.state.value.selecting)
        vm.toggle(ids[0])
        assertFalse(vm.state.value.actions.markRead)
        assertTrue(vm.state.value.actions.markUnread)
        assertFalse(vm.state.value.actions.download)
        vm.toggle(ids[1])
        assertTrue(vm.state.value.actions.markRead)
        assertTrue(vm.state.value.actions.markUnread)
    }

    @Test
    fun `mark read and unread change the unread counts`() = runTest {
        val core = testCore(main.dispatcher)
        stock(core)
        val vm = LibraryViewModel(core)
        vm.toggle(vm.state.value.items.first().titleId)
        vm.selectAll()
        assertEquals(3, vm.state.value.selected.size)
        vm.markRead()
        assertTrue(vm.state.value.items.all { it.unreadCount == 0u })
        assertEquals(UiText.plural(R.plurals.result_marked_read, 3), vm.state.value.result?.done)
        val one = vm.state.value.items.first().titleId
        vm.toggle(one)
        vm.markUnread()
        assertTrue(vm.state.value.items.first { it.titleId == one }.unreadCount > 0u)
    }

    @Test
    fun `download unread queues chapters once`() = runTest {
        val core = testCore(main.dispatcher)
        val ids = stock(core)
        val vm = LibraryViewModel(core)
        vm.toggle(ids[0])
        vm.downloadUnread()
        assertEquals(R.plurals.result_queued, (vm.state.value.result?.done as UiText.Plural).id)
        vm.resultShown()
        vm.toggle(ids[0])
        assertFalse(vm.state.value.actions.download)
        vm.downloadUnread()
        assertEquals(UiText.res(R.string.result_nothing_to_download), vm.state.value.result?.done)
    }

    @Test
    fun `remove takes the selected titles out`() = runTest {
        val core = testCore(main.dispatcher)
        val ids = stock(core)
        val vm = LibraryViewModel(core)
        vm.toggle(ids[0])
        vm.toggle(ids[1])
        vm.remove()
        assertEquals(listOf(ids[2]), vm.state.value.items.map { it.titleId })
        assertEquals(0, vm.state.value.result?.failed)
        assertFalse(vm.state.value.selecting)
    }

    @Test
    fun `folders tick for all, keep mixed ones as they are, and one tracker folder at most`() = runTest {
        val core = testCore(main.dispatcher)
        val ids = stock(core)
        core.createFolder("Weekend")
        core.createFolder("Later")
        val folders = core.folders()
        val weekend = folders.first { it.name == "Weekend" }.id
        val later = folders.first { it.name == "Later" }.id
        val (reading, completed) = folders.filter { it.name == "Reading" || it.name == "Completed" }.map { it.id }
        core.setTitleFolders(ids[0], listOf(later, reading))

        val vm = LibraryViewModel(core)
        vm.toggle(ids[0])
        vm.toggle(ids[1])
        vm.openFolders()
        val choices = vm.state.value.folderChoices!!.associateBy { it.folder.id }
        assertEquals(Membership.SOME, choices.getValue(later).chosen)
        assertEquals(Membership.NONE, choices.getValue(weekend).chosen)
        vm.toggleFolder(weekend)
        vm.toggleFolder(completed)
        assertEquals(Membership.NONE, vm.state.value.folderChoices!!.first { it.folder.id == reading }.chosen)
        vm.applyFolders()
        assertEquals(setOf(weekend, later, completed), core.call { titleFolders(ids[0]) }.toSet())
        assertEquals(setOf(weekend, completed), core.call { titleFolders(ids[1]) }.toSet())
    }

    @Test
    fun `Resume shows only where the last read title is`() = runTest {
        val core = testCore(main.dispatcher)
        val ids = stock(core)
        core.createFolder("Weekend")
        val weekend = core.folders().first { it.name == "Weekend" }.id
        val vm = LibraryViewModel(core)
        assertFalse(vm.state.value.showResume)
        val title = vm.state.value.items.first { it.titleId == ids[0] }
        val chapter = core.call { storedChapters(title.sourceId, title.key) }.last()
        core.call { recordProgress(title.sourceId, title.key, chapter, 1u, 10u) }
        core.recordOpened(title.sourceId, title.key)
        vm.selectFolder(null)
        assertEquals(chapter.key, vm.state.value.resume?.chapterKey)
        assertTrue(vm.state.value.showResume)
        vm.selectFolder(weekend)
        assertFalse(vm.state.value.showResume)
        vm.selectFolder(null)
        core.setSettings(core.settings().copy(resumeButton = false))
        assertFalse(vm.state.value.showResume)
        assertNull(vm.state.value.result)
    }
}
