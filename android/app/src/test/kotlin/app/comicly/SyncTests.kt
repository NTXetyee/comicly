package app.comicly

import android.app.Application
import android.content.Context
import androidx.activity.ComponentDialog
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.CoreException
import app.comicly.core.ManualEntry
import app.comicly.core.ManualSearchResult
import app.comicly.core.ManualTracker
import app.comicly.core.SyncLogItem
import app.comicly.core.SyncLogKind
import app.comicly.core.TrackedTitle
import app.comicly.core.Tracker
import app.comicly.core.TrackerSearchResult
import app.comicly.core.TrackerStatus
import app.comicly.data.CoreGateway
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.title.TitleViewModel
import app.comicly.ui.tracking.EntryForm
import app.comicly.ui.tracking.LinkTitlesViewModel
import app.comicly.ui.tracking.LocalTracking
import app.comicly.ui.tracking.SendState
import app.comicly.ui.tracking.SyncCenterScreen
import app.comicly.ui.tracking.SyncCenterViewModel
import app.comicly.ui.tracking.TrackingSheet
import app.comicly.ui.tracking.TrackingSheetContent
import app.comicly.ui.tracking.TrackingSheetViewModel
import app.comicly.ui.tracking.logDetail
import app.comicly.ui.tracking.logTitle
import app.comicly.ui.tracking.scoreText
import app.comicly.ui.tracking.statusesFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/** Answers for the tracker on the sheet, the Sync center and Link titles, and notes what was asked. */
class SyncCalls(core: CoreGateway) : FakeCalls(core) {
    var entry: TrackedTitle? = null
    var others = emptyList<ManualTracker>()
    var found = listOf(searchResult(5, "Ashen Crown"))
    var manualFound = listOf(manualResult("2", "Ashen Crown"))
    var refreshed: ManualEntry? = null
    var refreshFails: Exception? = null
    var log = emptyList<SyncLogItem>()
    var undoFails: Exception? = null
    var updateFails: Exception? = null
    val asked = mutableListOf<String>()

    override suspend fun entry(titleId: Long) = entry

    override suspend fun update(titleId: Long, status: TrackerStatus?, progress: Int?, score: Double?) {
        updateFails?.let { throw it }
        asked += "update $status $progress $score"
    }

    /** Holds a search back until it is completed. */
    var searchWaits: CompletableDeferred<Unit>? = null

    override suspend fun search(tracker: Tracker, query: String): List<TrackerSearchResult> {
        asked += "search ${tracker.name} $query"
        searchWaits?.await()
        return found
    }

    override suspend fun track(titleId: Long, result: TrackerSearchResult, status: TrackerStatus?) {
        asked += "track ${result.mediaId} $status"
    }

    override suspend fun removeEntry(titleId: Long) {
        asked += "remove"
    }

    override suspend fun unlink(titleId: Long) {
        asked += "unlink $titleId"
    }

    override suspend fun forget(tracker: Tracker, mediaId: Long) {
        asked += "forget $mediaId"
        entry = null
        titles = titles.filterNot { it.mediaId == mediaId }
    }

    override suspend fun manualTrackers(titleId: Long) = others

    override suspend fun manualSearch(tracker: Tracker, query: String): List<ManualSearchResult> {
        asked += "manualSearch ${tracker.name} $query"
        return manualFound
    }

    override suspend fun manualTrack(titleId: Long, tracker: Tracker, result: ManualSearchResult, status: TrackerStatus?): ManualEntry {
        asked += "manualTrack ${tracker.name} ${result.remoteId} $status"
        return manualEntry()
    }

    override suspend fun manualSave(titleId: Long, tracker: Tracker, status: TrackerStatus, progress: Int, score: Double): ManualEntry {
        asked += "manualSave ${tracker.name} $status $progress $score"
        return manualEntry(status, progress, score)
    }

    override suspend fun manualRefresh(titleId: Long, tracker: Tracker): ManualEntry? {
        refreshFails?.let { throw it }
        return refreshed
    }

    override suspend fun manualStop(titleId: Long, tracker: Tracker, removeFromList: Boolean) {
        asked += "manualStop ${tracker.name} $removeFromList"
    }

    override suspend fun log(limit: Int) = log

    override suspend fun undo(id: Long) {
        undoFails?.let { throw it }
        asked += "undo $id"
        log = log.map { if (it.id == id) it.copy(canUndo = false, undone = true) else it }
    }

    override suspend fun link(tracker: Tracker, mediaId: Long, sourceId: String, key: String): Long {
        asked += "link $mediaId $sourceId $key"
        return 99
    }

    override suspend fun searchAgain(tracker: Tracker) {
        asked += "searchAgain"
    }
}

fun searchResult(id: Long, title: String, listStatus: TrackerStatus? = null) = TrackerSearchResult(
    Tracker.ANI_LIST, id, title, emptyList(), null, "MANGA", 112u, 2022, "RELEASING", listStatus, 90u, null,
)

fun manualResult(id: String, title: String) = ManualSearchResult(
    Tracker.MY_ANIME_LIST, id, title, emptyList(), null, "LIGHT_NOVEL", 0u, 1989, "", TrackerStatus.ON_HOLD, 300u, 9.0,
)

fun manualEntry(status: TrackerStatus = TrackerStatus.READING, progress: Int = 90, score: Double = 8.0) =
    ManualEntry("2", "Ashen Crown", null, status, progress.toUInt(), score, 112u, 0)

fun manualTracker(
    tracker: Tracker,
    connected: Boolean = true,
    entry: ManualEntry? = null,
    local: Int = 97,
    behind: Int = 0,
) = ManualTracker(tracker, connected, "ntx".takeIf { connected }, entry, local.toUInt(), behind.toUInt(), 10u, true)

fun entryOf(titleId: Long, progress: Int = 3, status: TrackerStatus = TrackerStatus.READING, removed: Boolean = false) =
    trackedTitle(7, titleId, removed).copy(progress = progress.toUInt(), status = status, chapters = 112u, score = 87.0)

fun logItem(id: Long, kind: SyncLogKind, value: String, previous: String? = null, canUndo: Boolean = true, undone: Boolean = false, tracker: Tracker = Tracker.ANI_LIST) =
    SyncLogItem(id, System.currentTimeMillis() / 1000 - 14 * 60, tracker, 5, 9, "Ashen Crown", kind, value, previous, canUndo, undone)

/** Demo titles in the library. */
private suspend fun CoreGateway.stock(count: Int): List<Long> = browse(DEMO, null, null, emptyList(), 1).items.take(count).map {
    mangaWithChapters(DEMO, it.key)
    addToLibrary(DEMO, it.key, emptyList())
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class SyncTests {
    @get:Rule val main = MainDispatcherRule()

    private val core = testCore()
    private val calls = SyncCalls(core)
    private val rig by lazy { Rig(core, main.dispatcher, calls = calls) }
    private val resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun signedIn() = rig.signedIn(Tracker.ANI_LIST)

    private suspend fun sheet(titleId: Long? = null): Pair<Long, TrackingSheetViewModel> {
        val id = titleId ?: core.stock(1).single()
        return id to TrackingSheetViewModel(rig.tracking, id)
    }

    @Test
    fun `log rows read like the design`() {
        val now = System.currentTimeMillis()
        val sent = logItem(1, SyncLogKind.PROGRESS_SENT, "97", "95")
        assertEquals("Ashen Crown → Ch. 97", logTitle(resources, sent))
        assertEquals("Sent to AniList · AniList had 95 · 14 min ago", logDetail(resources, sent, now))
        assertTrue(logDetail(resources, logItem(2, SyncLogKind.PROGRESS_SENT, "40", "97"), now).startsWith("Sent to AniList · lowered from 97"))
        val status = logItem(3, SyncLogKind.STATUS_PULLED, "PAUSED", "CURRENT")
        assertEquals("Ashen Crown → On Hold", logTitle(resources, status))
        assertTrue(logDetail(resources, status, now).startsWith("Changed on AniList · was Reading"))
        val added = logItem(4, SyncLogKind.ADDED, "planning")
        assertEquals("Ashen Crown added", logTitle(resources, added))
        assertTrue(logDetail(resources, added, now).startsWith("From AniList · Plan to Read"))
        val undone = logItem(5, SyncLogKind.CREATED, "PLANNING", canUndo = false, undone = true, tracker = Tracker.KITSU)
        assertEquals("Ashen Crown added to Kitsu", logTitle(resources, undone))
        assertTrue(logDetail(resources, undone, now).endsWith("undone"))
    }

    @Test
    fun `scores have no trailing zeros and MangaUpdates has no rereading`() {
        assertEquals("87", scoreText(87.0))
        assertEquals("8.5", scoreText(8.5))
        assertFalse(TrackerStatus.REREADING in statusesFor(Tracker.MANGA_UPDATES))
        assertTrue(TrackerStatus.REREADING in statusesFor(Tracker.KITSU))
        assertNull(EntryForm(TrackerStatus.READING, "", "").progressValue)
        assertFalse(EntryForm(TrackerStatus.READING, "", "").differs(TrackerStatus.READING, 3, 0.0))
    }

    @Test
    fun `a tracked title shows its entry and saves only what changed`() = runTest {
        signedIn()
        val (id, _) = core.stock(1).single() to Unit
        calls.entry = entryOf(id)
        val vm = TrackingSheetViewModel(rig.tracking, id)
        val state = vm.state.value
        assertEquals(EntryForm(TrackerStatus.READING, "3", "87"), state.form)
        assertFalse(state.changed)
        assertEquals(SendState.SYNCED, state.send)
        assertEquals(100, state.scoreMax)
        vm.confirm()
        assertTrue(calls.asked.isEmpty())

        vm.edit(state.form.copy(progress = "12"))
        assertTrue(vm.state.value.changed)
        vm.confirm()
        assertEquals(listOf("update null 12 null"), calls.asked)
        assertTrue(vm.state.value.closed)
    }

    @Test
    fun `a failed save keeps the sheet open and says why`() = runTest {
        signedIn()
        val id = core.stock(1).single()
        calls.entry = entryOf(id)
        calls.updateFails = CoreException.Tracker("AniList said no.")
        val vm = TrackingSheetViewModel(rig.tracking, id)
        vm.edit(vm.state.value.form.copy(status = TrackerStatus.DROPPED))
        vm.confirm()
        assertEquals(UiText.Plain("AniList said no."), vm.state.value.error)
        assertFalse(vm.state.value.closed)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun `what was typed survives a change from outside, an untouched form follows it`() = runTest {
        signedIn()
        val id = core.stock(1).single()
        calls.entry = entryOf(id)
        val vm = TrackingSheetViewModel(rig.tracking, id)
        calls.entry = entryOf(id, progress = 4)
        vm.load()
        assertEquals("4", vm.state.value.form.progress)
        vm.edit(vm.state.value.form.copy(progress = "20"))
        calls.entry = entryOf(id, progress = 5)
        vm.load()
        assertEquals("20", vm.state.value.form.progress)
    }

    @Test
    fun `a waiting change shows on the sheet`() = runTest {
        signedIn()
        val id = core.stock(1).single()
        calls.entry = entryOf(id)
        calls.queue = listOf(queued("You're offline.").copy(mediaId = 7))
        assertEquals(SendState.WAITING, TrackingSheetViewModel(rig.tracking, id).state.value.send)
        calls.queue = listOf(queued().copy(mediaId = 7))
        assertEquals(SendState.SENDING, TrackingSheetViewModel(rig.tracking, id).state.value.send)
    }

    @Test
    fun `an untracked title is searched by name and tracked with an automatic status`() = runTest {
        signedIn()
        val (_, vm) = sheet()
        val title = vm.state.value.title
        assertTrue(title.isNotEmpty())
        assertEquals(listOf("search ANI_LIST $title"), calls.asked)
        assertNull(vm.state.value.search.selected)
        vm.confirm()
        assertEquals(1, calls.asked.size)
        vm.select("5")
        vm.confirm()
        assertEquals("track 5 null", calls.asked.last())
        assertTrue(vm.state.value.closed)
    }

    @Test
    fun `nothing found says so`() = runTest {
        signedIn()
        calls.found = emptyList()
        val (_, vm) = sheet()
        assertEquals(UiText.res(R.string.sheet_nothing_found, "AniList"), vm.state.value.search.message)
    }

    @Test
    fun `signed out, nothing is searched`() = runTest {
        val (_, vm) = sheet()
        assertFalse(vm.state.value.signedIn)
        assertTrue(calls.asked.isEmpty())
    }

    @Test
    fun `stopping unlinks, removes when asked, and only forgets an entry removed there`() = runTest {
        signedIn()
        val id = core.stock(1).single()
        calls.entry = entryOf(id)
        TrackingSheetViewModel(rig.tracking, id).stop(remove = false)
        TrackingSheetViewModel(rig.tracking, id).stop(remove = true)
        calls.entry = entryOf(id, removed = true)
        val vm = TrackingSheetViewModel(rig.tracking, id)
        vm.stop(remove = false)
        assertEquals(listOf("unlink $id", "remove", "forget 7"), calls.asked.filterNot { it.startsWith("search") })
        // The title can be tracked again right away.
        assertFalse(vm.state.value.closed)
        assertNull(vm.state.value.entry)
        assertTrue(vm.state.value.searching)
    }

    @Test
    fun `editing by hand prefills the chapters read here and sends only on Save`() = runTest {
        val entry = manualEntry(progress = 90)
        val info = manualTracker(Tracker.MY_ANIME_LIST, entry = entry, behind = 7)
        calls.others = listOf(info)
        calls.refreshed = entry
        val (_, vm) = sheet()
        vm.openManual(info)
        val page = vm.state.value.manual!!
        assertEquals("97", page.form.progress)
        assertTrue(page.changed)
        vm.edit(page.form.copy(progress = "90"))
        assertFalse(vm.state.value.manual!!.changed)
        vm.confirm()
        assertTrue(calls.asked.isEmpty())
        vm.edit(page.form.copy(score = "11"))
        vm.confirm()
        assertEquals(listOf("manualSave MY_ANIME_LIST READING 97 10.0"), calls.asked)
        assertNull(vm.state.value.manual)
    }

    @Test
    fun `an entry that is gone offers to track again, and an unreadable one keeps what was saved`() = runTest {
        val info = manualTracker(Tracker.MY_ANIME_LIST, entry = manualEntry())
        calls.others = listOf(info)
        calls.refreshed = null
        val (_, vm) = sheet()
        vm.openManual(info)
        assertNull(vm.state.value.manual!!.entry)
        assertEquals(UiText.res(R.string.sheet_gone, "MyAnimeList"), vm.state.value.manual!!.note)
        assertTrue(calls.asked.single().startsWith("manualSearch MY_ANIME_LIST"))

        vm.closeManual()
        calls.refreshFails = CoreException.Network("offline")
        vm.openManual(info)
        assertEquals("97", vm.state.value.manual!!.form.progress)
        assertEquals(R.string.sheet_stale, (vm.state.value.manual!!.note as UiText.Res).id)
    }

    @Test
    fun `finding a title by hand needs three letters, then tracks the pick`() = runTest {
        val info = manualTracker(Tracker.MY_ANIME_LIST)
        calls.others = listOf(info)
        val (_, vm) = sheet()
        vm.openManual(info)
        vm.setQuery("ab")
        vm.search()
        assertEquals(UiText.res(R.string.sheet_search_short), vm.state.value.manual!!.search.message)
        vm.setQuery("Ashen")
        vm.search()
        assertEquals("manualSearch MY_ANIME_LIST Ashen", calls.asked.last())
        vm.select("2")
        vm.setNewStatus(TrackerStatus.PLANNING)
        vm.confirm()
        assertEquals("manualTrack MY_ANIME_LIST 2 PLANNING", calls.asked.last())
        assertNull(vm.state.value.manual)
        // The preferred tracker's search is its own.
        assertTrue(vm.state.value.search.results.isEmpty())
    }

    @Test
    fun `a search cut short by another tracker's page runs again on the way back`() = runTest {
        signedIn()
        val info = manualTracker(Tracker.MY_ANIME_LIST)
        calls.others = listOf(info)
        calls.searchWaits = CompletableDeferred()
        val (_, vm) = sheet()
        vm.load()
        assertTrue(vm.state.value.search.searching)
        vm.openManual(info)
        calls.searchWaits = null
        val before = calls.asked.toList()
        vm.load()
        assertEquals(before, calls.asked)
        vm.closeManual()
        assertFalse(vm.state.value.search.searching)
        assertEquals(1, vm.state.value.search.results.size)
    }

    @Test
    fun `stopping by hand passes on whether to remove it there`() = runTest {
        val info = manualTracker(Tracker.KITSU, entry = manualEntry())
        calls.others = listOf(info)
        calls.refreshed = manualEntry()
        val (_, vm) = sheet()
        vm.openManual(info)
        vm.stop(remove = true)
        assertEquals("manualStop KITSU true", calls.asked.last())
        assertNull(vm.state.value.manual)
    }

    @Test
    fun `the real core offers the other trackers to connect and never MangaDex`() = runTest {
        val tracking = Rig(core, main.dispatcher).tracking
        val real = app.comicly.tracking.TrackerCalls(core)
        val id = core.stock(1).single()
        val others = real.manualTrackers(id)
        assertFalse(others.any { it.tracker == Tracker.MANGA_DEX || it.tracker == Tracker.ANI_LIST })
        assertTrue(others.none { it.connected })
        assertNull(real.entry(id))
        assertTrue(real.log(10).isEmpty())
        assertTrue(tracking.core === core)
    }

    @Test
    fun `the sync center counts what waits and what needs attention, and undo stays on the row`() = runTest {
        signedIn()
        calls.titles = listOf(trackedTitle(1, null), trackedTitle(2, null), trackedTitle(3, 4), trackedTitle(4, 5, removed = true))
        calls.queue = listOf(queued("You're offline."))
        calls.log = listOf(logItem(2, SyncLogKind.PROGRESS_SENT, "97", "95"), logItem(1, SyncLogKind.ADDED, "reading", canUndo = false))
        val vm = SyncCenterViewModel(rig.tracking)
        vm.load()
        val state = vm.state.value
        assertEquals(2, state.unlinked)
        assertEquals(1, state.removed)
        assertEquals(1, state.queue.size)
        assertEquals(calls.log[0].at * 1000, state.pushedAt)

        vm.undo(2)
        assertEquals("undo 2", calls.asked.last())
        val undone = vm.state.value.log.first()
        assertTrue(undone.undone)
        assertFalse(undone.canUndo)
        assertNull(vm.state.value.undoing)

        calls.undoFails = CoreException.Tracker("it's on your AniList list again already")
        vm.undo(1)
        assertEquals(UiText.Plain("It’s on your AniList list again already."), vm.state.value.message)
    }

    @Test
    fun `the sync center shows nothing of an account when there is none`() = runTest {
        calls.log = listOf(logItem(1, SyncLogKind.PROGRESS_SENT, "1"))
        val vm = SyncCenterViewModel(rig.tracking)
        vm.load()
        assertNull(vm.state.value.account)
        assertTrue(vm.state.value.log.isEmpty())
    }

    @Test
    fun `link titles sorts the list and finds library titles the tracker doesn't have`() = runTest {
        signedIn()
        val ids = core.stock(2)
        calls.titles = listOf(trackedTitle(1, null), trackedTitle(2, ids[0]), trackedTitle(3, null, removed = true))
        val vm = LinkTitlesViewModel(rig.tracking)
        vm.load()
        val state = vm.state.value
        assertEquals(listOf(1L), state.unlinked.map { it.mediaId })
        assertEquals(listOf(2L), state.linked.map { it.mediaId })
        assertEquals(listOf(3L), state.removed.map { it.mediaId })
        // Neither title has an entry on a real list here.
        assertEquals(ids.toSet(), state.untracked.map { it.titleId }.toSet())

        vm.searchAgain()
        vm.keep(state.removed.single())
        assertEquals(listOf("searchAgain", "forget 3"), calls.asked)
        assertTrue(vm.state.value.removed.isEmpty())
    }

    @Test
    fun `linking searches the sources, and another source replaces the old title`() = runTest {
        signedIn()
        val old = core.stock(1).single()
        val name = core.library(null).single().name
        calls.titles = listOf(trackedTitle(2, old).copy(title = name))
        val vm = LinkTitlesViewModel(rig.tracking)
        vm.load()
        vm.openLink(vm.state.value.linked.single())
        val search = vm.state.value.link!!
        assertFalse(search.searching)
        assertTrue(search.results.isNotEmpty())
        vm.link()
        assertTrue(calls.asked.isEmpty())
        val pick = search.results.first()
        vm.select(pick.id)
        vm.link()
        assertEquals("link 2 ${pick.sourceId} ${pick.key}", calls.asked.single())
        assertNull(vm.state.value.link)
        assertTrue(core.library(null).isEmpty())
    }

    @Test
    fun `removing a title removed on the tracker takes it out of the library`() = runTest {
        signedIn()
        val id = core.stock(1).single()
        calls.titles = listOf(trackedTitle(3, id, removed = true))
        val vm = LinkTitlesViewModel(rig.tracking)
        vm.load()
        vm.remove(vm.state.value.removed.single())
        assertTrue(core.library(null).isEmpty())
    }

    @Test
    fun `the title page knows how the title stands on the tracker`() = runTest {
        signedIn()
        val key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        core.mangaWithChapters(DEMO, key)
        val id = core.addToLibrary(DEMO, key, emptyList())
        calls.entry = entryOf(id)
        calls.queue = listOf(queued().copy(mediaId = 7))
        val vm = TitleViewModel(core, DEMO, key, calls = calls)
        var tracking = vm.state.value.tracking
        assertTrue(tracking.signedIn)
        assertEquals(TrackerStatus.READING, tracking.tracked?.status)
        assertTrue(tracking.sending)

        calls.entry = entryOf(id, removed = true)
        calls.queue = emptyList()
        vm.reloadTracking()
        tracking = vm.state.value.tracking
        assertNull(tracking.tracked)
        assertFalse(tracking.sending)
    }
}

/** The sheet's and the Sync center's buttons, on their content. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h915dp")
class SyncScreenTests {
    @get:Rule val compose = createComposeRule()

    private val core = testCore()
    private val calls = SyncCalls(core)
    private val dispatcher = kotlinx.coroutines.test.UnconfinedTestDispatcher()
    private val rig by lazy { Rig(core, dispatcher, calls = calls) }

    private fun show(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.setContent {
            ComiclyTheme {
                CompositionLocalProvider(LocalCoreGateway provides core, LocalTracking provides rig.tracking, content = content)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun `signed out, the sheet offers one Connect for the preferred tracker and no editing`() {
        val id = runBlocking { core.stock(1).single() }
        var connect: Tracker? = null
        val vm = TrackingSheetViewModel(rig.tracking, id)
        show { TrackingSheetContent(vm, onClose = {}, onConnect = { connect = it }) }
        compose.onNodeWithTag("sheet_confirm").assertDoesNotExist()
        compose.onNodeWithTag("sheet_search").assertDoesNotExist()
        compose.onNodeWithTag("sheet_connect").performClick()
        assertEquals(Tracker.ANI_LIST, connect)
    }

    @Test
    fun `an entry removed there stops at once, without a question`() {
        rig.signedIn(Tracker.ANI_LIST)
        val id = runBlocking { core.stock(1).single() }
        calls.entry = entryOf(id, removed = true)
        calls.found = emptyList()
        val vm = TrackingSheetViewModel(rig.tracking, id)
        // No text field until the entry is forgotten, which only a test window could draw.
        show { TrackingSheetContent(vm, onClose = {}, onConnect = {}) }
        compose.onNodeWithTag("sheet_confirm").assertDoesNotExist()
        compose.onNodeWithTag("sheet_stop").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("stop_confirm").assertDoesNotExist()
        assertTrue("forget 7" in calls.asked)
    }

    @Test
    fun `Save waits for a change, and stopping asks about the list`() {
        rig.signedIn(Tracker.ANI_LIST)
        val id = runBlocking { core.stock(1).single() }
        calls.entry = entryOf(id)
        val vm = TrackingSheetViewModel(rig.tracking, id)
        show { TrackingSheetContent(vm, onClose = {}, onConnect = {}) }
        compose.onNodeWithTag("sheet_confirm").assertIsNotEnabled()
        compose.onNodeWithTag("sheet_chapters_more").performScrollTo().performClick()
        compose.onNodeWithTag("sheet_confirm").assertIsEnabled()
        compose.onNodeWithTag("sheet_stop").performScrollTo().performClick()
        compose.onNodeWithTag("stop_remove").performClick()
        compose.onNodeWithTag("stop_confirm").performClick()
        compose.waitForIdle()
        assertEquals("remove", calls.asked.last())
    }

    @Test
    fun `the attention row opens Link titles and undo disappears from the row`() {
        rig.signedIn(Tracker.ANI_LIST)
        calls.titles = listOf(trackedTitle(1, null))
        calls.log = listOf(logItem(2, SyncLogKind.PROGRESS_SENT, "97", "95"))
        var linked = false
        show { SyncCenterScreen(onBack = {}, onLinkTitles = { linked = true }) }
        compose.onNodeWithText("1 AniList title has no source yet").performClick()
        assertTrue(linked)
        compose.onNodeWithTag("undo_2").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("undo_2").assertDoesNotExist()
        compose.onNodeWithText("undone", substring = true).assertExists()
    }

    @Test
    fun `Back on a tracker's page returns to the sheet, and only then closes it`() {
        rig.signedIn(Tracker.ANI_LIST)
        val id = runBlocking { core.stock(1).single() }
        calls.entry = entryOf(id)
        calls.others = listOf(manualTracker(Tracker.MY_ANIME_LIST, entry = manualEntry()))
        calls.refreshed = manualEntry()
        var dismissed = false
        // A text field in a sheet's window never idles here, so the clock is moved by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ComiclyTheme {
                CompositionLocalProvider(LocalCoreGateway provides core, LocalTracking provides rig.tracking) {
                    TrackingSheet(id, onDismiss = { dismissed = true })
                }
            }
        }
        fun settle() = compose.mainClock.advanceTimeBy(2_000)
        fun back() {
            (ShadowDialog.getLatestDialog() as ComponentDialog).onBackPressedDispatcher.onBackPressed()
            settle()
        }
        settle()
        compose.onNodeWithTag("sheet_action_MY_ANIME_LIST").performScrollTo()
        settle()
        compose.onNodeWithTag("sheet_action_MY_ANIME_LIST").performClick()
        settle()
        compose.onNodeWithTag("sheet_preferred").assertDoesNotExist()
        back()
        compose.onNodeWithTag("sheet_preferred").assertExists()
        assertFalse(dismissed)
        back()
        assertTrue(dismissed)
    }
}
