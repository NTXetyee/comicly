package app.comicly

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.Chapter
import app.comicly.core.ChapterProgress
import app.comicly.core.DownloadState
import app.comicly.core.ExportProgress
import app.comicly.core.HistoryEntry
import app.comicly.core.MangaStatus
import app.comicly.core.ResumePoint
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.history.groupByDay
import app.comicly.ui.title.ChapterActions
import app.comicly.ui.title.ChapterRow
import app.comicly.ui.title.CreateExportDocument
import app.comicly.ui.common.ExportDestination
import app.comicly.ui.title.ExportState
import app.comicly.ui.title.TitleUiState
import app.comicly.ui.title.TitleViewModel
import app.comicly.ui.common.displayName
import app.comicly.ui.title.offersMarkCompleted
import app.comicly.ui.title.resumeLabel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private fun chapter(n: Int, locked: Boolean = false, volume: Float? = null, title: String? = null) =
    Chapter("c$n", title, n.toFloat(), volume, null, emptyList(), null, null, null, locked)

private fun row(n: Int, read: Boolean = false, downloaded: Boolean = false, page: Int = 0, locked: Boolean = false) = ChapterRow(
    chapter(n, locked),
    if (read || page > 0) ChapterProgress("c$n", read, page.toUInt(), 20u, 0) else null,
    downloaded = downloaded,
)

/** The rules of the title page's buttons (ported from the Windows tests). */
class TitleRulesTest {
    @Test
    fun `actions show only when they change something`() {
        assertEquals(ChapterActions(download = true, deleteDownload = false, markRead = true, markUnread = false), ChapterActions.of(listOf(row(1), row(2))))
        assertEquals(
            ChapterActions(download = false, deleteDownload = true, markRead = false, markUnread = true),
            ChapterActions.of(listOf(row(1, read = true, downloaded = true))),
        )
        assertTrue(ChapterActions.of(listOf(row(1, page = 3))).markUnread)
        assertEquals(ChapterActions(true, true, true, true), ChapterActions.of(listOf(row(1, read = true, downloaded = true), row(2))))
        assertFalse(ChapterActions.of(listOf(row(1, locked = true))).download)
        assertFalse(ChapterActions.of(listOf(row(1).copy(queueState = DownloadState.QUEUED))).download)
    }

    @Test
    fun `download upscaled shows only where the device can upscale`() {
        assertFalse(ChapterActions.of(listOf(row(1))).downloadUpscaled)
        assertTrue(ChapterActions.of(listOf(row(1)), canUpscale = true).downloadUpscaled)
        assertTrue(ChapterActions.of(listOf(row(1, downloaded = true)), canUpscale = true).downloadUpscaled)
        val upscaled = row(1, downloaded = true).copy(upscaledScale = 2)
        val queued = row(2).copy(queueState = DownloadState.QUEUED, queueUpscale = 2)
        assertFalse(ChapterActions.of(listOf(upscaled, queued), canUpscale = true).downloadUpscaled)
    }

    @Test
    fun `mark as completed is offered at the end of a finished series`() {
        val rows = listOf(row(3), row(2, read = true), row(1, read = true))
        assertTrue(offersMarkCompleted(true, rows, "c3", MangaStatus.COMPLETED, false))
        assertFalse(offersMarkCompleted(true, rows, "c3", MangaStatus.ONGOING, false))
        assertFalse(offersMarkCompleted(true, rows, "c2", MangaStatus.COMPLETED, false))
        assertFalse(offersMarkCompleted(false, rows, "c3", MangaStatus.COMPLETED, false))
        val done = listOf(row(3, read = true), row(2, read = true))
        assertTrue(offersMarkCompleted(true, done, "c3", MangaStatus.ONGOING, false))
        assertFalse(offersMarkCompleted(true, done, "c3", MangaStatus.COMPLETED, true))
    }

    @Test
    fun `history is grouped by day, newest first`() {
        fun entry(id: Long, at: Long) = HistoryEntry(id, id, "t$id", "s", "k$id", null, null, null, at)
        val day = 86_400L
        val groups = groupByDay(listOf(entry(1, 3 * day + 100), entry(2, 3 * day + 50), entry(3, day + 10)), ZoneId.from(ZoneOffset.UTC))
        assertEquals(listOf(LocalDate.of(1970, 1, 4), LocalDate.of(1970, 1, 2)), groups.map { it.first })
        assertEquals(listOf(1L, 2L), groups.first().second.map { it.id })
    }

    @Test
    fun `the save dialog is told what kind of file it is`() {
        assertEquals("application/vnd.comicbook+zip", CreateExportDocument.mimeOf("A - Ch. 1.cbz"))
        assertEquals("application/zip", CreateExportDocument.mimeOf("A - 3 chapters.zip"))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TitleTextTest {
    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `chapter names use what the source gives`() {
        assertEquals("Vol. 2 Chapter 5 · Home", chapter(5, volume = 2f, title = "Home").displayName(resources))
        assertEquals("Chapter 5", chapter(5).displayName(resources))
        assertEquals("a name that only repeats the number", "Vol. 2 Chapter 5", chapter(5, volume = 2f, title = "Chapter 5").displayName(resources))
        assertEquals("Chapter 10.5", chapter(5).copy(number = 10.5f).displayName(resources))
        assertEquals("Extra", chapter(5, title = "Extra").copy(number = null).displayName(resources))
        assertEquals("Untitled chapter", chapter(5).copy(number = null).displayName(resources))
    }

    @Test
    fun `the button starts or continues`() {
        assertEquals("Start reading", resumeLabel(resources, ResumePoint(chapter(1), 0u, false)))
        assertEquals("Continue · Chapter 98", resumeLabel(resources, ResumePoint(chapter(98), 3u, true)))
    }
}

class TitlePageViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val temp = TemporaryFolder()

    private suspend fun firstKey(core: CoreGateway, index: Int = 0) = core.browse(DEMO, null, null, emptyList(), 1).items[index].key

    private suspend fun open(core: CoreGateway) = TitleViewModel(core, DEMO, firstKey(core))

    private fun TitleViewModel.addToLibrary() {
        onLibraryButton()
        confirmFolders(emptySet())
    }

    /** Core events may be handled a moment later, or on a core thread. */
    private suspend fun TitleViewModel.await(until: (TitleUiState) -> Boolean) {
        state.first(until)
    }

    private val TitleViewModel.rows get() = state.value.rows
    private fun TitleViewModel.select(vararg index: Int) = index.forEach { toggle(rows[it].key) }

    @Test
    fun `selection toggles, selects all and ends`() = runTest {
        val vm = open(testCore(main.dispatcher))
        vm.select(0, 1)
        assertTrue(vm.state.value.selecting)
        assertEquals(2, vm.state.value.selectedRows.size)
        vm.select(0, 1)
        assertFalse(vm.state.value.selecting)
        vm.selectAll()
        assertEquals(vm.rows.size, vm.state.value.selected.size)
        vm.clearSelection()
        assertFalse(vm.state.value.selecting)
    }

    @Test
    fun `mark read, unread and previous update the rows and the button`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = open(core)
        val count = vm.rows.size
        assertFalse(vm.state.value.resume!!.started)
        assertTrue(vm.rows.last().isResume) // the first chapter: the source lists newest first

        vm.select(count - 1)
        vm.markSelected(true)
        assertFalse(vm.state.value.selecting)
        assertTrue(vm.rows.last().isRead)
        assertTrue(vm.state.value.resume!!.started)
        assertEquals(vm.rows[count - 2].key, vm.state.value.resume!!.chapter.key)

        vm.select(count - 1)
        vm.markSelected(false)
        assertFalse(vm.rows.last().isRead)

        assertTrue(vm.state.value.hasUnreadFrom(vm.rows[count - 3].key))
        vm.select(count - 3)
        vm.markPreviousRead()
        assertEquals(listOf(true, true, true), vm.rows.takeLast(3).map { it.isRead })
        assertFalse(vm.rows[count - 4].isRead)
        assertFalse(vm.state.value.hasUnreadFrom(vm.rows[count - 3].key))
    }

    @Test
    fun `progress shows on the row of a chapter in progress`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = open(core)
        val key = vm.state.value.details!!.key
        val chapter = vm.rows.last().chapter
        core.call { recordProgress(DEMO, key, chapter, 4u, 20u) }
        vm.await { s -> s.rows.last().pageInProgress != null && s.resume?.started == true }
        assertEquals(5, vm.rows.last().pageInProgress)
        assertEquals(chapter.key, vm.state.value.resume!!.chapter.key)
    }

    @Test
    fun `everything read offers Completed on a library title, once`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = open(core)
        vm.selectAll()
        vm.markSelected(true)
        assertFalse(vm.state.value.offersCompleted) // not in the library
        vm.addToLibrary()
        assertTrue(vm.state.value.offersCompleted)
        assertNotNull(vm.state.value.resumeTarget) // Continue stays, it isn't dead
        vm.markCompleted()
        assertTrue(vm.state.value.inCompletedFolder)
        assertFalse(vm.state.value.offersCompleted)
    }

    @Test
    fun `queued downloads show on their rows and leave again`() = runTest {
        val core = testCore(main.dispatcher)
        core.call { pauseDownloads() } // nothing is fetched
        val vm = open(core)
        val total = vm.rows.size
        vm.select(0, 1)
        vm.downloadSelected()
        assertFalse(vm.state.value.selecting)
        assertTrue(vm.rows.take(2).all { it.queueState != null })
        assertNull(vm.rows[2].queueState)
        assertEquals(total - 2, vm.state.value.unreadToDownload)
        // Oldest first in the queue, whatever order the list shows.
        assertEquals(listOf(vm.rows[1].key, vm.rows[0].key), core.call { downloads() }.map { it.chapter.key })

        core.call { cancelAllDownloads() }
        vm.await { s -> s.rows.all { it.queueState == null } }

        vm.downloadAll()
        assertEquals(0, vm.state.value.allToDownload)
        core.call { cancelAllDownloads() }
    }

    @Test
    fun `remove from library keeps the chapters and history`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = open(core)
        vm.addToLibrary()
        assertTrue(vm.state.value.inLibrary)
        vm.removeFromLibrary()
        assertFalse(vm.state.value.inLibrary)
        assertTrue(vm.rows.isNotEmpty())
        assertEquals(1, core.history(10, 0).size)
    }

    @Test
    fun `a title removed elsewhere leaves the library here too`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = open(core)
        vm.addToLibrary()
        core.removeFromLibrary(vm.state.value.titleId!!)
        vm.await { !it.inLibrary }
    }

    @Test
    fun `without the source the stored chapters show and nothing dead is offered`() = runTest {
        val core = testCore(main.dispatcher)
        val key = firstKey(core)
        val first = TitleViewModel(core, DEMO, key)
        first.addToLibrary()
        val title = first.state.value.title
        core.uninstallSource(DEMO)

        val state = TitleViewModel(core, DEMO, key).state.value
        assertTrue(state.sourceMissing)
        assertTrue(state.offline)
        assertTrue(state.inLibrary)
        assertNull(state.details)
        assertEquals(title, state.title)
        assertNotNull(state.coverUrl)
        assertEquals(first.state.value.rows.size, state.rows.size)
        assertFalse(state.opens(state.rows.first()))
        assertTrue(state.opens(state.rows.first().copy(downloaded = true)))
        assertNull(state.resumeTarget)
    }

    @Test
    fun `an unknown title without its source says so`() = runTest {
        val core = testCore(main.dispatcher)
        val state = TitleViewModel(core, "nope", "nothing").state.value
        assertTrue(state.sourceMissing)
        assertFalse(state.hasContent)
        assertNotNull(state.error)
    }

    // Export ----------------------------------------------------------------------------------

    private class Document(private val fail: Boolean = false) {
        val bytes = ByteArrayOutputStream()
        var discarded = false
        val destination = ExportDestination("Documents/x.cbz", { if (fail) throw IOException("full") else bytes }, { discarded = true })
    }

    private suspend fun exporting(core: CoreGateway, run: (String, ExportProgress) -> Boolean) =
        TitleViewModel(core, DEMO, firstKey(core)) { _, _, _, dest, progress -> run(dest, progress) }

    @Test
    fun `export copies to the picked document and removes the temporary file`() = runTest {
        val vm = exporting(testCore(main.dispatcher)) { dest, progress ->
            File(dest).writeText("pages")
            progress.progress(1u, 1u)
        }
        val document = Document()
        val keys = listOf(vm.rows.first().key)
        assertTrue(vm.exportName(keys)!!.endsWith(".cbz"))
        assertTrue(vm.exportName(vm.rows.take(3).map { it.key })!!.endsWith("3 chapters.zip"))
        vm.select(0)
        vm.export(keys, document.destination, temp.root)
        assertEquals(ExportState.Done("Documents/x.cbz"), vm.state.value.export)
        assertEquals("pages", document.bytes.toString())
        assertFalse(document.discarded)
        assertFalse(vm.state.value.selecting)
        assertTrue(temp.root.list()!!.isEmpty())
        vm.dismissExport()
        assertNull(vm.state.value.export)
    }

    @Test
    fun `a cancelled export leaves nothing behind`() = runTest {
        lateinit var vm: TitleViewModel
        vm = exporting(testCore(main.dispatcher)) { dest, progress ->
            File(dest).writeText("half")
            vm.cancelExport()
            progress.progress(1u, 2u)
        }
        val document = Document()
        vm.export(listOf(vm.rows.first().key), document.destination, temp.root)
        assertNull(vm.state.value.export)
        assertTrue(document.discarded)
        assertEquals(0, document.bytes.size())
        assertTrue(temp.root.list()!!.isEmpty())
    }

    @Test
    fun `a failed export says what went wrong and cleans up`() = runTest {
        val vm = exporting(testCore(main.dispatcher)) { dest, _ -> File(dest).writeText("pages").let { true } }
        val document = Document(fail = true)
        vm.export(listOf(vm.rows.first().key), document.destination, temp.root)
        val failed = vm.state.value.export as ExportState.Failed
        assertEquals(UiText.res(R.string.export_write_failed), failed.reason)
        assertTrue(document.discarded)
        assertTrue(temp.root.list()!!.isEmpty())
    }
}
