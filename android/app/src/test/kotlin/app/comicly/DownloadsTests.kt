package app.comicly

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.comicly.downloads.DownloadNotifications
import app.comicly.ui.ComiclyApp
import app.comicly.ui.downloads.DownloadsContent
import app.comicly.ui.downloads.DownloadsUiState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import app.comicly.core.Chapter
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.core.CoreEvent
import app.comicly.core.DownloadItem
import app.comicly.core.DownloadState
import app.comicly.data.CoreGateway
import app.comicly.downloads.DownloadHost
import app.comicly.downloads.DownloadNotificationPermission
import app.comicly.downloads.DownloadPause
import app.comicly.downloads.DownloadStorage
import app.comicly.downloads.DownloadWorker
import app.comicly.downloads.DownloadsLink
import app.comicly.downloads.FinishTally
import app.comicly.downloads.Finished
import app.comicly.downloads.HoldReason
import app.comicly.downloads.MemoryPauseStore
import app.comicly.downloads.ProgressInfo
import app.comicly.downloads.UPDATE_MS
import app.comicly.downloads.downloadPrefs
import app.comicly.downloads.formatBytes
import app.comicly.downloads.hasActiveWork
import app.comicly.downloads.keepAlive
import app.comicly.downloads.progressOf
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.downloads.DownloadRow
import app.comicly.ui.downloads.DownloadSettingsViewModel
import app.comicly.ui.downloads.DownloadsViewModel
import app.comicly.ui.downloads.QueueAction
import app.comicly.ui.downloads.SectionKind
import app.comicly.ui.downloads.chapterLabel
import app.comicly.ui.downloads.detailOf
import app.comicly.ui.downloads.locationsOf
import app.comicly.ui.downloads.queueAction
import app.comicly.ui.downloads.sectionsOf
import app.comicly.ui.downloads.withProgress
import coil3.ImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import java.io.File
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.robolectric.annotation.Config

fun downloadItem(
    id: Long,
    state: DownloadState,
    title: String = "Ashen Crown",
    number: Float? = 100f + id,
    done: Int = 0,
    total: Int? = null,
    error: String? = null,
    upscale: Int = 0,
) = DownloadItem(
    id = id,
    sourceId = DEMO,
    mangaKey = "m-$title",
    title = title,
    chapter = chapter("c$id", number),
    state = state,
    pagesDone = done.toUInt(),
    pageCount = total?.toUInt(),
    error = error,
    upscale = upscale.toUInt(),
)

private fun chapter(key: String, number: Float?) = Chapter(
    key = key, title = null, number = number, volume = null, dateUploaded = null,
    scanlators = emptyList(), lang = null, url = null, thumbnail = null, locked = false,
)

/** Queues the first demo title's chapters; unit tests have no network (build.gradle.kts), so they fail. */
private suspend fun enqueueDemo(core: CoreGateway, count: Int = 2): Pair<String, List<Chapter>> {
    val manga = core.browse(DEMO, null, null, emptyList(), 1).items.first()
    val chapters = core.mangaWithChapters(DEMO, manga.key).chapters.take(count)
    core.call { enqueueDownloads(DEMO, manga.key, chapters) }
    return manga.key to chapters
}

private fun waitFor(what: String, check: suspend () -> Boolean) = runBlocking {
    withTimeout(180_000) { while (!check()) delay(20) }
}

private suspend fun CoreGateway.queue() = call { downloads() }

class DownloadRulesTest {
    @Test
    fun `only queued and running items keep the service`() {
        assertFalse(hasActiveWork(emptyList()))
        listOf(DownloadState.PAUSED, DownloadState.FAILED, DownloadState.WAITING_TO_UPSCALE).forEach {
            assertFalse(it.name, hasActiveWork(listOf(downloadItem(1, it))))
        }
        listOf(DownloadState.QUEUED, DownloadState.DOWNLOADING, DownloadState.UPSCALING).forEach {
            assertTrue(it.name, hasActiveWork(listOf(downloadItem(1, DownloadState.FAILED), downloadItem(2, it))))
        }
    }

    @Test
    fun `progress is about the running chapter and counts what is left`() {
        val items = listOf(
            downloadItem(1, DownloadState.DOWNLOADING, done = 3, total = 9),
            downloadItem(2, DownloadState.QUEUED),
            downloadItem(3, DownloadState.FAILED),
        )
        assertEquals(ProgressInfo(items[0], 2), progressOf(items))
        assertNull(progressOf(listOf(downloadItem(3, DownloadState.FAILED))))
    }

    @Test
    fun `sizes read like the other apps`() {
        assertEquals("12 bytes", formatBytes(12, Locale.US))
        assertEquals("1.42 GB", formatBytes((1.42 * 1024 * 1024 * 1024).toLong(), Locale.US))
        assertEquals("618 MB", formatBytes(618L * 1024 * 1024, Locale.US))
    }

    @Test
    fun `sections keep the core's order`() {
        val rows = listOf(
            downloadItem(1, DownloadState.DOWNLOADING),
            downloadItem(2, DownloadState.QUEUED),
            downloadItem(3, DownloadState.WAITING_TO_UPSCALE),
            downloadItem(4, DownloadState.QUEUED),
            downloadItem(5, DownloadState.FAILED),
        ).map { DownloadRow(it) }
        val sections = sectionsOf(rows)
        assertEquals(listOf(SectionKind.DOWNLOADING, SectionKind.WAITING, SectionKind.FAILED), sections.map { it.kind })
        assertEquals(listOf(2L, 3L, 4L), sections[1].rows.map { it.item.id })
    }

    @Test
    fun `row texts`() {
        fun detail(item: DownloadItem, waiting: Boolean = false) = detailOf(item, waiting)
        assertEquals(UiText.res(R.string.downloads_pages, 14, 32), detail(downloadItem(1, DownloadState.DOWNLOADING, done = 14, total = 32)))
        assertEquals(UiText.res(R.string.downloads_starting), detail(downloadItem(1, DownloadState.DOWNLOADING)))
        assertEquals(
            UiText.res(R.string.downloads_upscaling_pages, 8, 40, 2),
            detail(downloadItem(1, DownloadState.UPSCALING, done = 8, total = 40, upscale = 2)),
        )
        assertEquals(UiText.res(R.string.downloads_waiting_upscale), detail(downloadItem(1, DownloadState.WAITING_TO_UPSCALE, upscale = 2)))
        assertEquals(UiText.res(R.string.downloads_waiting_then_upscale, 2), detail(downloadItem(1, DownloadState.QUEUED, upscale = 2)))
        assertEquals(UiText.res(R.string.downloads_paused), detail(downloadItem(1, DownloadState.PAUSED)))
        assertEquals(UiText.res(R.string.downloads_waiting_network), detail(downloadItem(1, DownloadState.PAUSED), waiting = true))
        assertEquals(
            UiText.res(R.string.downloads_failed_check),
            detail(downloadItem(1, DownloadState.FAILED, error = "https://site.invalid/x")),
        )
        assertEquals(
            UiText.res(R.string.downloads_failed_network),
            detail(downloadItem(1, DownloadState.FAILED, error = "page 3: network error: HTTP 500")),
        )
        assertEquals(UiText.res(R.string.downloads_failed), detail(downloadItem(1, DownloadState.FAILED, error = "disk full")))
        assertEquals(UiText.res(R.string.downloads_chapter_short, "12.5"), chapterLabel(downloadItem(1, DownloadState.QUEUED, number = 12.5f)))
        assertEquals(UiText.Plain("c1"), chapterLabel(downloadItem(1, DownloadState.QUEUED, number = null)))
    }

    @Test
    fun `progress changes only its row`() {
        val rows = listOf(
            downloadItem(1, DownloadState.QUEUED),
            downloadItem(2, DownloadState.QUEUED),
            downloadItem(3, DownloadState.PAUSED),
        ).map { DownloadRow(it) }
        val after = withProgress(rows, 1, 4u, 20u)
        assertEquals(DownloadState.DOWNLOADING, after[0].item.state)
        assertEquals(UiText.res(R.string.downloads_pages, 4, 20), detailOf(after[0].item, false))
        assertSame(rows[1], after[1])
        assertSame(rows, withProgress(rows, 3, 4u, 20u)) // a late report for a paused row
        assertSame(rows, withProgress(rows, 9, 4u, 20u))
    }

    @Test
    fun `the top bar offers only what applies`() {
        fun rows(vararg states: DownloadState) = states.mapIndexed { i, s -> DownloadRow(downloadItem(i.toLong(), s)) }
        assertNull(queueAction(emptyList(), emptySet()))
        assertNull(queueAction(rows(DownloadState.FAILED), emptySet()))
        assertEquals(QueueAction.PAUSE, queueAction(rows(DownloadState.DOWNLOADING, DownloadState.PAUSED), emptySet()))
        assertEquals(QueueAction.RESUME, queueAction(rows(DownloadState.PAUSED, DownloadState.FAILED), emptySet()))
        // Waiting for a connection is not the user's pause.
        assertEquals(QueueAction.PAUSE, queueAction(rows(DownloadState.PAUSED), setOf(HoldReason.NETWORK)))
    }

    @Test
    fun `one notice per batch`() {
        val tally = FinishTally()
        val oldFailure = downloadItem(1, DownloadState.FAILED)
        assertNull(tally.queue(listOf(oldFailure)))
        tally.downloaded(DEMO, "m", "a")
        tally.downloaded(DEMO, "m", "a") // upscaled: reported twice
        tally.downloaded(DEMO, "m", "b")
        // Paused still counts as pending.
        assertNull(tally.queue(listOf(downloadItem(3, DownloadState.PAUSED), oldFailure)))
        assertEquals(Finished(2, 1), tally.queue(listOf(oldFailure, downloadItem(3, DownloadState.FAILED))))
        assertNull(tally.queue(listOf(oldFailure, downloadItem(3, DownloadState.FAILED))))
        // Retried, and failing again.
        assertNull(tally.queue(listOf(downloadItem(3, DownloadState.QUEUED), oldFailure)))
        assertEquals(Finished(0, 1), tally.queue(listOf(oldFailure, downloadItem(3, DownloadState.FAILED))))
    }

    @Test
    fun `the service stays while there is work and updates at most twice a second`() = runTest {
        var items = listOf(downloadItem(1, DownloadState.DOWNLOADING, total = 9))
        val updates = mutableListOf<Long>()
        val job = launch {
            keepAlive({ items }) { updates += testScheduler.currentTime }
        }
        repeat(20) {
            advanceTimeBy(100)
            items = listOf(downloadItem(1, DownloadState.DOWNLOADING, done = it, total = 100))
        }
        assertTrue(job.isActive)
        assertTrue(updates.zipWithNext().all { (a, b) -> b - a >= UPDATE_MS })
        // Only a failed chapter left: the service ends, after a short look for a successor.
        items = listOf(downloadItem(1, DownloadState.FAILED))
        advanceTimeBy(1000)
        assertTrue(job.isActive)
        advanceTimeBy(3000)
        assertTrue(job.isCompleted)
    }

    @Test
    fun `a paused queue needs no service`() = runTest {
        keepAlive({ listOf(downloadItem(1, DownloadState.PAUSED)) }) { throw AssertionError("nothing to show") }
        assertEquals(0L, testScheduler.currentTime)
    }
}

class DownloadPauseTest : CoreTest() {
    private val core = testCore()
    private val store = MemoryPauseStore()
    private var now = 1_000_000L
    private val pause = DownloadPause(core, store) { now }

    @After fun emptyQueue() = runBlocking { core.call { cancelAllDownloads() } }

    /** A queue that stays put: paused first, so the demo downloads never run. */
    private suspend fun pausedByCore() {
        core.call { pauseDownloads() }
        enqueueDemo(core)
    }

    private suspend fun isPaused() = core.queue().any { it.state == DownloadState.PAUSED }

    @Test
    fun `a lost connection pauses and its return resumes`() = runBlocking {
        pause.block(HoldReason.NETWORK)
        assertEquals(setOf(HoldReason.NETWORK), pause.held.value)
        enqueueDemo(core)
        assertTrue(core.queue().all { it.state == DownloadState.PAUSED })
        pause.unblock(HoldReason.NETWORK)
        assertTrue(pause.held.value.isEmpty())
        assertFalse(isPaused())
    }

    @Test
    fun `the user's pause is never lifted`() = runBlocking {
        enqueueDemo(core)
        pause.userPause()
        waitFor("paused") { core.queue().all { it.state == DownloadState.PAUSED || it.state == DownloadState.FAILED } }
        pause.block(HoldReason.NETWORK)
        pause.unblock(HoldReason.NETWORK)
        core.call { enqueueDownloads(DEMO, downloads().first().mangaKey, emptyList()) }
        assertTrue(pause.held.value.isEmpty())
        // Also with an empty queue, where the core can't show that it is paused.
        core.call { cancelAllDownloads() }
        pause.block(HoldReason.NETWORK)
        pause.unblock(HoldReason.NETWORK)
        enqueueDemo(core)
        assertTrue(core.queue().all { it.state == DownloadState.PAUSED })
    }

    @Test
    fun `a pause somebody else made is left alone`() = runBlocking {
        pausedByCore() // as a browser check does
        pause.block(HoldReason.NETWORK)
        pause.unblock(HoldReason.NETWORK)
        assertTrue(isPaused())
    }

    @Test
    fun `resume all without a connection starts by itself later`() = runBlocking {
        pausedByCore()
        pause.block(HoldReason.NETWORK)
        assertFalse(pause.userResume())
        assertTrue(isPaused())
        assertEquals(setOf(HoldReason.NETWORK), pause.held.value)
        pause.unblock(HoldReason.NETWORK)
        assertFalse(isPaused())
    }

    @Test
    fun `pause all while waiting for a connection stays paused`() = runBlocking {
        pause.block(HoldReason.NETWORK)
        enqueueDemo(core)
        pause.userPause()
        pause.unblock(HoldReason.NETWORK)
        assertTrue(core.queue().all { it.state == DownloadState.PAUSED })
    }

    @Test
    fun `both reasons must end`() = runBlocking {
        enqueueDemo(core, 0)
        pause.block(HoldReason.SYSTEM)
        pause.block(HoldReason.NETWORK)
        enqueueDemo(core)
        pause.unblock(HoldReason.SYSTEM)
        assertTrue(isPaused())
        pause.unblock(HoldReason.NETWORK)
        assertFalse(isPaused())
    }

    @Test
    fun `the app's pause survives a restart`() = runBlocking {
        pause.block(HoldReason.NETWORK)
        enqueueDemo(core)
        val again = DownloadPause(core, store)
        assertEquals(setOf(HoldReason.NETWORK), again.held.value)
        again.unblock(HoldReason.NETWORK)
        assertFalse(isPaused())
    }

    @Test
    fun `chapters the lost connection failed are retried, older failures are not`() = runBlocking {
        enqueueDemo(core, 1)
        waitFor("first failed") { core.queue().single().state == DownloadState.FAILED }
        val old = core.queue().single().id
        pause.observe(core.queue())
        pause.block(HoldReason.NETWORK)
        // A chapter that was under way when the connection went and failed after the pause.
        val manga = core.browse(DEMO, null, null, emptyList(), 1).items.first()
        val second = core.mangaWithChapters(DEMO, manga.key).chapters[1]
        core.call { resumeDownloads(); enqueueDownloads(DEMO, manga.key, listOf(second)) }
        waitFor("second failed") { core.queue().count { it.state == DownloadState.FAILED } == 2 }
        core.call { pauseDownloads() }
        val new = core.queue().first { it.id != old }.id
        // The listener runs before each core call returns: what the queue looked like on the way.
        val seen = java.util.concurrent.CopyOnWriteArrayList<Map<Long, DownloadState>>()
        core.addListener { event ->
            if (event == CoreEvent.DownloadsChanged) seen += runBlocking { core.queue() }.associate { it.id to it.state }
        }
        pause.unblock(HoldReason.NETWORK)
        assertTrue(seen.toString(), seen.any { it[new] != DownloadState.FAILED })
        assertTrue(seen.toString(), seen.all { it[old] == DownloadState.FAILED })
    }
}

class DownloadsViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()
    private val cores = mutableListOf<CoreGateway>()
    private val models = ViewModelStore()

    /** Ends the view models and the queues, so nothing reports into later tests. */
    @After fun tearDown() {
        models.clear()
        cores.forEach { runBlocking { it.call { cancelAllDownloads() } } }
    }

    /** Core events arrive from the core's threads too, so the state is waited for. */
    private suspend fun DownloadsViewModel.until(check: (DownloadsUiState) -> Boolean) =
        withTimeout(180_000) { state.first(check) }

    private fun viewModel(core: CoreGateway, store: MemoryPauseStore = MemoryPauseStore()) =
        DownloadsViewModel(core, DownloadPause(core, store)).also { models.put("vm${cores.size}", it) }

    @Test
    fun `failed downloads show and can be retried or cancelled`() = runBlocking<Unit> {
        val core = testCore(main.dispatcher).also { cores += it }
        val vm = viewModel(core)
        assertTrue(vm.state.value.rows.isEmpty())
        enqueueDemo(core, 1)
        // Suspends rather than blocks: the events have to be able to reach the view model.
        try {
            withTimeout(150_000) { vm.state.first { s -> s.rows.singleOrNull()?.item?.state == DownloadState.FAILED } }
        } catch (e: Exception) {
            throw AssertionError("core=${core.queue().map { it.state to (it.pagesDone to it.pageCount) }} vm=${vm.state.value}")
        }
        assertEquals(SectionKind.FAILED, vm.state.value.sections.single().kind)
        assertNull(vm.state.value.action)
        core.call { pauseDownloads() }
        vm.retry(vm.state.value.rows.single().item.id)
        vm.until { s -> s.rows.singleOrNull()?.item?.state == DownloadState.PAUSED }
        vm.cancel(vm.state.value.rows.single().item.id)
        vm.until { it.rows.isEmpty() }
        enqueueDemo(core)
        vm.until { it.rows.size == 2 }
        vm.cancelAll()
        vm.until { it.rows.isEmpty() }
    }

    @Test
    fun `pause all, resume all and moving waiting rows`() = runBlocking<Unit> {
        val core = testCore(main.dispatcher).also { cores += it }
        core.call { pauseDownloads() }
        val (_, chapters) = enqueueDemo(core, 3)
        val vm = viewModel(core)
        vm.until { it.action == QueueAction.RESUME }
        val keys = { vm.state.value.rows.map { it.item.chapter.key } }
        assertEquals(chapters.map { it.key }, keys())
        vm.move(vm.state.value.rows[2].item.id, -2)
        assertEquals(listOf(2, 0, 1).map { chapters[it].key }, keys())
        assertEquals(keys(), core.queue().map { it.chapter.key })
        vm.move(vm.state.value.rows[0].item.id, 1)
        assertEquals(listOf(0, 2, 1).map { chapters[it].key }, keys())
        vm.move(vm.state.value.rows[0].item.id, -1) // already first
        assertEquals(listOf(0, 2, 1).map { chapters[it].key }, keys())
        vm.togglePause()
        assertFalse(core.queue().any { it.state == DownloadState.PAUSED })
    }

    @Test
    fun `a browser check is shown, then the item retried`() = runBlocking<Unit> {
        val core = testCore(main.dispatcher).also { cores += it }
        core.call { pauseDownloads() }
        enqueueDemo(core, 1)
        val store = MemoryPauseStore().apply { userPaused = true }
        val vm = viewModel(core, store)
        vm.until { it.rows.isNotEmpty() }
        val item = vm.state.value.rows.single().item
        var asked: String? = null
        core.browserCheck = { url -> asked = url; null }
        val row = DownloadRow(item.copy(state = DownloadState.FAILED, error = "https://site.invalid/check"))
        vm.passCheckAndRetry(row)
        assertEquals("https://site.invalid/check", asked)
        // Closed: nothing changes.
        assertEquals(DownloadState.PAUSED, core.queue().single().state)
        core.browserCheck = { app.comicly.data.WebSessionData(listOf("a=b"), "agent") }
        vm.passCheckAndRetry(row)
        withTimeout(10_000) { while (core.queue().single().state == DownloadState.PAUSED) delay(20) }
    }
}

class DownloadsAndroidTest : CoreTest() {
    @get:Rule val compose = createComposeRule()

    private val context: Application get() = ApplicationProvider.getApplicationContext()

    private fun host(core: CoreGateway, inFront: Boolean, starts: MutableList<String> = mutableListOf()) = DownloadHost(
        context, core, DownloadPause(core, MemoryPauseStore()), isOnline = { true }, inFront = { inFront },
        startWorker = { starts += "work" }, waitForNetwork = { starts += "network" },
    )

    @Test
    fun `the worker starts for a queue left from last time, once`() = runBlocking {
        val core = testCore()
        val starts = mutableListOf<String>()
        val host = host(core, true, starts)
        host.sync()
        assertTrue(starts.isEmpty())
        core.call { pauseDownloads() }
        enqueueDemo(core)
        host.sync()
        assertTrue(starts.isEmpty())
        // Offline: paused by the app, and a wake-up for when the network is back.
        core.call { resumeDownloads(); cancelAllDownloads() }
        host.networkChanged(false)
        enqueueDemo(core)
        host.sync()
        assertEquals("network", starts.last())
        assertFalse("work" in starts)
        starts.clear()
        host.networkChanged(true)
        host.sync()
        assertTrue(starts.count { it == "work" } <= 1)
    }

    @Test
    fun `a system stop pauses unless the app is in front, and opening resumes`() = runBlocking {
        val core = testCore()
        core.call { resumeDownloads() }
        val front = host(core, true)
        front.stoppedBySystem()
        assertTrue(front.pause.held.value.isEmpty())
        val back = host(core, false)
        back.stoppedBySystem()
        assertEquals(setOf(HoldReason.SYSTEM), back.pause.held.value)
        enqueueDemo(core)
        assertTrue(core.queue().all { it.state == DownloadState.PAUSED })
        back.opened()
        assertTrue(back.pause.held.value.isEmpty())
        assertFalse(core.queue().any { it.state == DownloadState.PAUSED })
    }

    @Test
    fun `the worker ends at once without work`() = runBlocking {
        val host = host(testCore(), false)
        assertEquals(ListenableWorker.Result.success(), worker(host).doWork())
    }

    private fun worker(host: DownloadHost) = TestListenableWorkerBuilder<DownloadWorker>(context)
        .setWorkerFactory(
            object : androidx.work.WorkerFactory() {
                override fun createWorker(appContext: android.content.Context, workerClassName: String, params: WorkerParameters): ListenableWorker =
                    DownloadWorker(appContext, params) { host }
            },
        )
        .build()

    @Test
    fun `a worker Android stops in the background pauses the queue`() = runBlocking {
        val core = testCore()
        val host = host(core, false)
        enqueueDemo(core, 4) // unreachable pages: the core is busy retrying for a while
        val job = launch(Dispatchers.Default) { worker(host).doWork() }
        delay(700)
        assertTrue(job.isActive)
        job.cancel()
        job.join()
        assertEquals(setOf(HoldReason.SYSTEM), host.pause.held.value)
        waitFor("paused") { core.queue().none { it.state == DownloadState.QUEUED || it.state == DownloadState.DOWNLOADING } }
        core.call { cancelAllDownloads() }
    }

    @Test
    fun `the notification permission is asked once, when something is queued`() {
        val core = testCore()
        var asked = 0
        val registry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                assertEquals(Manifest.permission.POST_NOTIFICATIONS, input)
                asked++
            }
        }
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = registry
        }
        downloadPrefs(context).edit().clear().commit()
        compose.setContent {
            CompositionLocalProvider(LocalCoreGateway provides core, LocalActivityResultRegistryOwner provides owner) {
                DownloadNotificationPermission()
            }
        }
        compose.waitForIdle()
        assertEquals("not at launch", 0, asked)
        runBlocking { core.call { pauseDownloads() } }
        compose.waitForIdle()
        assertEquals("nothing queued", 0, asked)
        runBlocking { enqueueDemo(core) }
        compose.waitForIdle()
        assertEquals(1, asked)
        runBlocking { core.call { cancelAllDownloads() }; enqueueDemo(core) }
        compose.waitForIdle()
        assertEquals(1, asked)
    }

    @Test
    fun `dragging a waiting row and its accessibility actions move it`() {
        val moves = mutableListOf<Pair<Long, Int>>()
        val rows = (1L..3L).map { DownloadRow(downloadItem(it, DownloadState.QUEUED)) }
        var opened = 0
        compose.setContent {
            CompositionLocalProvider(LocalCoreGateway provides testCore()) {
                DownloadsContent(
                    DownloadsUiState(loading = false, rows = rows),
                    onBack = null,
                    onOpen = { opened++ },
                    onMove = { row, by -> moves += row.item.id to by },
                )
            }
        }
        compose.onNodeWithTag("download_1").performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(20) { moveBy(Offset(0f, height / 10f)) }
            up()
        }
        compose.waitForIdle()
        assertEquals(listOf(1L to 2), moves)
        assertEquals("a long press is not a tap", 0, opened)
        val actions = compose.onNodeWithTag("download_2").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Move up", "Move down"), actions.map { it.label })
        compose.runOnIdle { actions.first().action() }
        assertEquals(2L to -1, moves.last())
        compose.onNodeWithTag("download_2").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `notification texts`() {
        fun text(n: android.app.Notification, key: String) = n.extras.getCharSequence(key)?.toString()
        DownloadNotifications.createChannel(context)
        val progress = DownloadNotifications.progress(
            context,
            ProgressInfo(downloadItem(1, DownloadState.DOWNLOADING, number = 12f, done = 14, total = 32), 3),
        )
        assertEquals("Ashen Crown · Chapter 12", text(progress, android.app.Notification.EXTRA_TITLE))
        assertEquals("14 of 32 pages", text(progress, android.app.Notification.EXTRA_TEXT))
        assertEquals("3 left", text(progress, android.app.Notification.EXTRA_SUB_TEXT))
        assertEquals(listOf("Pause", "Cancel all"), progress.actions.map { it.title.toString() })
        val done = DownloadNotifications.finished(context, Finished(2, 1))
        assertEquals("Downloads finished", text(done, android.app.Notification.EXTRA_TITLE))
        assertEquals("2 chapters downloaded · 1 download failed", text(done, android.app.Notification.EXTRA_TEXT))
        val failed = DownloadNotifications.finished(context, Finished(0, 2))
        assertEquals("Downloads failed", text(failed, android.app.Notification.EXTRA_TITLE))
        assertEquals("2 downloads failed", text(failed, android.app.Notification.EXTRA_TEXT))
    }

    private fun tapNotification() {
        compose.setContent { CompositionLocalProvider(LocalCoreGateway provides testCore()) { ComiclyApp() } }
        compose.waitForIdle()
        DownloadsLink.requested.value = true
        compose.waitForIdle()
        compose.onNodeWithText("No downloads").assertExists()
        assertFalse(DownloadsLink.requested.value)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-mdpi")
    fun `a tapped notification opens Downloads on a phone`() {
        tapNotification()
        // Pushed in the Library tab: back returns to the library.
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("No downloads").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-mdpi")
    fun `a tapped notification opens Downloads on a tablet`() {
        tapNotification()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
    }

    @Test
    fun `the notification's intent asks for the screen`() {
        DownloadsLink.consumed()
        DownloadsLink.handle(Intent())
        assertFalse(DownloadsLink.requested.value)
        DownloadsLink.handle(Intent().putExtra(DownloadsLink.EXTRA, DownloadsLink.DOWNLOADS))
        assertTrue(DownloadsLink.requested.value)
        DownloadsLink.consumed()
    }

    @Test
    fun `downloads go to the app's folder by default and its files load`() = runBlocking {
        val core = CoreGateway(Core(CoreConfig(dataDir = context.filesDir.absolutePath, demoSources = false)), Dispatchers.Unconfined, false)
        val phone = DownloadStorage.phoneDir(context)
        assertEquals(phone.path, core.call { downloadDir() })
        phone.mkdirs()
        val page = File(phone, "0001.png")
        android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888)
            .let { bitmap -> page.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) } }
        val url = page.toURI().toString().replaceFirst("file:/", "file:///")
        val request = core.imageRequest(DEMO, url)
        val result = ImageLoader(context).execute(ImageRequest.Builder(context).data(request.url).build())
        assertTrue(result.toString(), result is SuccessResult)
    }

    @Test
    fun `phone or card`() = runBlocking {
        val phone = File(context.filesDir, "downloads")
        val card = File(context.cacheDir, "card/downloads")
        assertTrue(locationsOf(phone.path, phone, emptyList()) { 1 }.isEmpty())
        val missing = locationsOf("/storage/1234-ABCD/Android/data/app.comicly/files/downloads", phone, emptyList()) { 1 }
        assertEquals(listOf(false, true), missing.map { it.selected })
        assertNull(missing.last().freeBytes)

        val core = CoreGateway(Core(CoreConfig(dataDir = context.filesDir.absolutePath, demoSources = false)), Dispatchers.Unconfined, false)
        core.call { setDownloadDir(phone.path) }
        Dispatchers.setMain(Dispatchers.Unconfined)
        val vm = DownloadSettingsViewModel(core, phone) { listOf(card) }
        withTimeout(10_000) { vm.state.first { it.locations.size == 2 } }
        vm.choose(card.path)
        val state = withTimeout(10_000) { vm.state.first { s -> s.locations.lastOrNull()?.selected == true } }
        assertEquals(card.path, core.call { downloadDir() })
        assertTrue(File(card, ".nomedia").exists())
        assertNotNull(state.usedBytes)
        Dispatchers.resetMain()
    }
}
