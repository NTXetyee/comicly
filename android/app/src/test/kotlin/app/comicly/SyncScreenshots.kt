package app.comicly

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.SyncLogKind
import app.comicly.core.Theme
import app.comicly.core.Tracker
import app.comicly.core.TrackerStatus
import app.comicly.data.CoreGateway
import app.comicly.ui.title.ChapterRow
import app.comicly.ui.title.TitleActions
import app.comicly.ui.title.TitlePage
import app.comicly.ui.title.TitleUiState
import app.comicly.ui.tracking.LinkSearchContent
import app.comicly.ui.tracking.LinkTitlesScreen
import app.comicly.ui.tracking.LinkTitlesViewModel
import app.comicly.ui.tracking.LocalTracking
import app.comicly.ui.tracking.StopDialog
import app.comicly.ui.tracking.SyncCenterScreen
import app.comicly.ui.tracking.TitleTracking
import app.comicly.ui.tracking.TrackingSheetContent
import app.comicly.ui.tracking.TrackingSheetViewModel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

abstract class SyncShots : ScreenshotBase() {
    private val dispatcher = UnconfinedTestDispatcher()
    protected lateinit var rig: Rig
    protected lateinit var fake: SyncCalls
    protected var titles = emptyList<Long>()

    protected fun tracked(
        theme: Theme = Theme.DARK,
        trueBlack: Boolean = false,
        setup: suspend Rig.() -> Unit = {},
        content: @Composable () -> Unit,
    ) {
        show(theme, trueBlack) { core ->
            val made = remember {
                fake = SyncCalls(core)
                Rig(core, dispatcher, calls = fake).also {
                    rig = it
                    runBlocking {
                        titles = stock(core, 3)
                        it.setup()
                    }
                }
            }
            CompositionLocalProvider(LocalTracking provides made.tracking) { content() }
        }
    }

    protected suspend fun Rig.typical() {
        signedIn(Tracker.ANI_LIST, "reader")
        fake.entry = entryOf(titles[0], progress = 97)
        fake.others = listOf(
            manualTracker(Tracker.MY_ANIME_LIST, entry = manualEntry(progress = 90), behind = 7),
            manualTracker(Tracker.KITSU, connected = false),
            manualTracker(Tracker.MANGA_UPDATES),
            manualTracker(Tracker.MANGA_BAKA),
        )
        fake.refreshed = manualEntry(progress = 90)
        fake.found = listOf(searchResult(5, "Ashen Crown", TrackerStatus.READING), searchResult(6, "Ashen Crown: Embers"), searchResult(8, "The Ashen King"))
        fake.manualFound = listOf(manualResult("2", "Ashen Crown"), manualResult("3", "Ashen Crown: Embers"))
    }

    protected suspend fun Rig.center() {
        signedIn(Tracker.ANI_LIST, "reader")
        fake.titles = listOf(
            trackedTitle(1, null).copy(title = "The Lantern Keeper"),
            trackedTitle(2, null).copy(title = "Return of the Frost Sovereign", progress = 0u, status = TrackerStatus.PLANNING),
            trackedTitle(3, titles[0]).copy(title = "Ashen Crown"),
            trackedTitle(4, titles[1], removed = true).copy(title = "Seven Days to Doomsday"),
        )
        fake.queue = listOf(queued("AniList didn't answer. Try again in a moment.").copy(title = "Ashen Crown", value = "98"))
        fake.log = listOf(
            logItem(6, SyncLogKind.PROGRESS_SENT, "97", "95"),
            logItem(5, SyncLogKind.STATUS_PULLED, "PAUSED", "CURRENT").copy(title = "Neon Ronin"),
            logItem(4, SyncLogKind.ADDED, "planning").copy(title = "Spring at Koen High"),
            logItem(3, SyncLogKind.PROGRESS_SENT, "12", "10", canUndo = false, undone = true).copy(title = "Iron Petal"),
            logItem(2, SyncLogKind.CREATED, "CURRENT", canUndo = false).copy(title = "Kaiju Apartment 3B"),
        )
    }

    /** The sheet's content in a surface like the sheet's: a real sheet's text fields never idle here. */
    protected fun sheet(theme: Theme = Theme.DARK, trueBlack: Boolean = false, setup: suspend Rig.() -> Unit = { typical() }, manual: Tracker? = null) {
        tracked(theme, trueBlack, setup) {
            val vm = remember { TrackingSheetViewModel(rig.tracking, titles[0]) }
            remember { manual?.let { t -> vm.openManual(fake.others.first { it.tracker == t }) } }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                Box(contentAlignment = Alignment.BottomCenter) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        modifier = Modifier.widthIn(max = 640.dp).padding(top = 24.dp),
                    ) {
                        Box(Modifier.padding(top = 16.dp)) { TrackingSheetContent(vm, onClose = {}, onConnect = {}) }
                    }
                }
            }
        }
    }

    protected fun center(theme: Theme = Theme.DARK, trueBlack: Boolean = false, setup: suspend Rig.() -> Unit = { center() }) =
        tracked(theme, trueBlack, setup) { SyncCenterScreen(onBack = {}, onLinkTitles = {}) }

    protected fun linkTitles(theme: Theme = Theme.DARK, trueBlack: Boolean = false, setup: suspend Rig.() -> Unit = { center() }) =
        tracked(theme, trueBlack, setup) { LinkTitlesScreen(onBack = {}) }

    protected fun linkSheet(theme: Theme = Theme.DARK) = tracked(theme, setup = { center() }) {
        val vm = remember {
            LinkTitlesViewModel(rig.tracking).also {
                runBlocking { it.load().join() }
                val name = runBlocking { rig.core.library(null).first().name }
                it.openLink(trackedTitle(1, null).copy(title = name))
                it.select(it.state.value.link!!.results.first().id)
            }
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Box(Modifier.padding(top = 16.dp)) { LinkSearchContent(vm.state.value.link!!, "AniList", {}, {}, {}, {}) }
        }
    }

    protected fun titlePage(theme: Theme = Theme.DARK, wide: Boolean = false, tracking: (Long) -> TitleTracking) {
        show(theme) { core ->
            val state = remember { runBlocking { titleState(core, tracking) } }
            TitlePage(state, wide, TitleActions())
        }
    }

    private suspend fun titleState(core: CoreGateway, tracking: (Long) -> TitleTracking): TitleUiState {
        val item = core.browse(DEMO, null, null, emptyList(), 1).items.first()
        val result = core.mangaWithChapters(DEMO, item.key)
        return TitleUiState(
            sourceId = DEMO,
            loading = false,
            title = result.details.title,
            coverUrl = result.details.coverUrl,
            details = result.details,
            sourceName = "Comicly Demo",
            rows = result.chapters.map { ChapterRow(it) },
            titleId = 1,
            tracking = tracking(1),
        )
    }

    protected fun synced(id: Long) = TitleTracking(signedIn = true, entry = entryOf(id, progress = 97))
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class SyncPhoneScreenshots : SyncShots() {
    @Test fun sheetDark() { sheet(); shot("phone_M6_dark") }
    @Test fun sheetLight() { sheet(Theme.LIGHT); shot("phone_M6_light") }
    @Test fun sheetBlack() { sheet(trueBlack = true); shot("phone_M6_black") }

    @Test fun sheetOthers() {
        sheet()
        compose.onNodeWithTag("sheet_MANGA_BAKA").performScrollTo()
        shot("phone_M6_others_dark")
    }

    @Test fun sheetLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        sheet()
        shot("phone_M6_large")
        compose.onNodeWithTag("sheet_MY_ANIME_LIST").performScrollTo()
        shot("phone_M6_large_others")
    }

    @Test fun sheetSignedOut() {
        sheet(setup = { fake.others = listOf(manualTracker(Tracker.MY_ANIME_LIST, connected = false), manualTracker(Tracker.KITSU, connected = false)) })
        shot("phone_M6_signed_out_dark")
    }

    @Test fun manualEdit() { sheet(manual = Tracker.MY_ANIME_LIST); shot("phone_M7_dark") }
    @Test fun manualEditLight() { sheet(Theme.LIGHT, manual = Tracker.MY_ANIME_LIST); shot("phone_M7_light") }

    @Test fun manualSearch() {
        sheet(manual = Tracker.MANGA_UPDATES)
        compose.onNodeWithTag("result_2").performClick()
        shot("phone_M8_manual_dark")
    }

    @Test fun preferredSearch() {
        sheet(Theme.LIGHT, setup = { typical(); fake.entry = null })
        compose.onNodeWithTag("result_5").performClick()
        shot("phone_M8_light")
    }

    @Test fun stopDialog() {
        tracked {
            Surface(Modifier.fillMaxSize()) { StopDialog(Tracker.ANI_LIST, preferred = true, onStop = {}, onDismiss = {}) }
        }
        compose.onNodeWithTag("stop_remove").performClick()
        shotTop("phone_M6_stop_dark")
    }

    @Test fun centerDark() {
        center()
        shot("phone_L8_dark")
        compose.onNodeWithTag("log_2").performScrollTo()
        shot("phone_L8_dark_end")
    }

    @Test fun centerLight() { center(Theme.LIGHT); shot("phone_L8_light") }
    @Test fun centerBlack() { center(trueBlack = true); shot("phone_L8_black") }

    @Test fun centerUndone() {
        center()
        compose.onNodeWithTag("undo_6").performScrollTo().performClick()
        shot("phone_L8_undone_dark")
    }

    @Test fun centerLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        center()
        shot("phone_L8_large")
        compose.onNodeWithTag("undo_6").performScrollTo()
        shot("phone_L8_large_log")
    }

    @Test fun centerEmpty() { center(Theme.LIGHT) { signedIn(Tracker.ANI_LIST, "reader") }; shot("phone_L8_empty_light") }
    @Test fun centerSignedOut() { center(setup = {}); shot("phone_L8_signed_out_dark") }

    @Test fun link() { linkTitles(); shot("phone_link_dark") }
    @Test fun linkLight() { linkTitles(Theme.LIGHT); shot("phone_link_light") }

    @Test fun linkLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        linkTitles(trueBlack = true)
        shot("phone_link_large_black")
    }

    @Test fun linkSignedOut() { linkTitles(setup = {}); shot("phone_link_signed_out_dark") }
    @Test fun linkSearch() { linkSheet(); shot("phone_link_sheet_dark") }

    @Test fun titleSynced() { titlePage { synced(it) }; shot("phone_title_tracked_dark") }
    @Test fun titleWaiting() { titlePage(Theme.LIGHT) { synced(it).copy(sending = true) }; shot("phone_title_waiting_light") }

    @Test fun titleLarge() {
        RuntimeEnvironment.setFontScale(1.5f)
        titlePage { TitleTracking(signedIn = true) }
        shot("phone_title_untracked_large")
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi", application = Application::class)
class SyncTabletScreenshots : SyncShots() {
    @Test fun sheetDark() { sheet(); shot("tablet_M6_dark") }
    @Test fun manualLight() { sheet(Theme.LIGHT, manual = Tracker.MY_ANIME_LIST); shot("tablet_M7_light") }
    @Test fun syncCenter() { center(); shot("tablet_L8_dark") }
    @Test fun link() { linkTitles(Theme.LIGHT); shot("tablet_link_light") }
    @Test fun title() { titlePage(wide = true) { synced(it) }; shot("tablet_title_tracked_dark") }
}
