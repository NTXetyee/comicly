package app.comicly

import app.comicly.core.FilterValue
import app.comicly.core.OnboardingStep
import app.comicly.core.Theme
import app.comicly.ui.browse.BrowseViewModel
import app.comicly.ui.browse.SourceViewModel
import app.comicly.ui.history.HistoryViewModel
import app.comicly.ui.library.LibraryViewModel
import app.comicly.ui.onboarding.OnboardingViewModel
import app.comicly.ui.search.SearchViewModel
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.settings.FolderDialog
import app.comicly.ui.settings.FoldersViewModel
import app.comicly.ui.title.TitleViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `All comes first, then the six tracker folders`() = runTest {
        val vm = LibraryViewModel(testCore(main.dispatcher))
        val tabs = vm.state.value.folders
        assertEquals(7, tabs.size)
        assertNull(tabs.first().id)
        assertEquals("Reading", tabs[1].name)
        assertTrue(vm.state.value.libraryEmpty)
    }

    @Test
    fun `folder row refreshes on FoldersChanged`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = LibraryViewModel(core)
        core.createFolder("Weekend")
        assertEquals("Weekend", vm.state.value.folders.last().name)
    }

    @Test
    fun `hiding the All folder selects the first tracker folder`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = LibraryViewModel(core)
        core.setSettings(core.settings().copy(showAllFolder = false))
        assertEquals(6, vm.state.value.folders.size)
        assertEquals(vm.state.value.folders.first().id, vm.state.value.selectedFolderId)
    }

    @Test
    fun `adding a title shows it with the All count and Resume`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = LibraryViewModel(core)
        val manga = core.browse(DEMO, null, null, emptyList(), 1).items.first()
        core.mangaWithChapters(DEMO, manga.key)
        core.recordOpened(DEMO, manga.key)
        core.addToLibrary(DEMO, manga.key, emptyList())
        assertEquals(listOf(manga.title), vm.state.value.items.map { it.name })
        assertEquals(1, vm.state.value.folders.first().count)
        assertEquals(manga.key, vm.state.value.resume?.key)
    }
}

class FoldersViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `create, rename, reorder and delete`() = runTest {
        val vm = FoldersViewModel(testCore(main.dispatcher))
        assertEquals(6, vm.state.value.trackerFolders.size)
        vm.startCreate(); vm.confirm("A")
        vm.startCreate(); vm.confirm("B")
        assertNull(vm.state.value.dialog)
        val (a, b) = vm.state.value.customFolders
        vm.reorder(listOf(b.id, a.id))
        assertEquals(listOf("B", "A"), vm.state.value.customFolders.map { it.name })
        vm.startRename(a); vm.confirm("Alpha")
        assertTrue(vm.state.value.customFolders.any { it.name == "Alpha" })
        vm.startDelete(vm.state.value.customFolders.first()); vm.confirm()
        assertEquals(1, vm.state.value.customFolders.size)
    }

    @Test
    fun `blank and duplicate names keep the dialog open with the core's error`() = runTest {
        val vm = FoldersViewModel(testCore(main.dispatcher))
        vm.startCreate()
        vm.confirm("   ")
        assertEquals(FolderDialog.Create, vm.state.value.dialog)
        assertEquals(R.string.error_invalid_name, vm.state.value.dialogError)
        vm.confirm("reading")
        assertEquals(R.string.error_duplicate_name, vm.state.value.dialogError)
    }

    @Test
    fun `locked tracker folder reports a message`() = runTest {
        val vm = FoldersViewModel(testCore(main.dispatcher))
        vm.startDelete(vm.state.value.trackerFolders.first())
        vm.confirm()
        assertNull(vm.state.value.dialog)
        assertEquals(R.string.error_folder_locked, vm.state.value.message)
    }
}

class AppearanceViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `theme, true black and columns go to the core`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = AppearanceViewModel(core)
        assertEquals(Theme.SYSTEM, vm.settings.value?.theme)
        vm.setTheme(Theme.LIGHT)
        vm.setTrueBlack(true)
        vm.setGridColumns(9)
        vm.setGridColumnsLandscape(12)
        vm.update { it.copy(incognito = true) }
        val s = core.settings()
        assertEquals(Theme.LIGHT, s.theme)
        assertTrue(s.trueBlack)
        assertEquals(5, s.gridColumnsPortrait.toInt())
        assertEquals(10, s.gridColumnsLandscape.toInt())
        assertTrue(s.incognito)
    }
}

class OnboardingViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `walks the core's pending steps and completes them`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = OnboardingViewModel(core)
        assertEquals(
            listOf(OnboardingStep.WELCOME, OnboardingStep.TRACKER, OnboardingStep.SOURCES, OnboardingStep.UPSCALING),
            vm.state.value.steps,
        )
        vm.next()
        assertEquals(OnboardingStep.TRACKER, vm.state.value.current)
        vm.back()
        vm.next()
        vm.skip()
        vm.next()
        vm.skip()
        assertTrue(vm.state.value.finished)
        assertTrue(core.pendingOnboardingSteps().isEmpty())
        assertTrue(OnboardingViewModel(core).state.value.finished)
    }
}

class BrowseViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `installed, available, install and update`() = runTest {
        val vm = BrowseViewModel(testCore(main.dispatcher))
        val demo = vm.state.value.installed.single { it.id == DEMO }
        assertTrue(demo.updateAvailable)
        assertTrue(vm.state.value.available.any { it.id == DEMO_JA })
        vm.install(DEMO_JA)
        assertTrue(vm.state.value.installed.any { it.id == DEMO_JA })
        assertFalse(vm.state.value.available.any { it.id == DEMO_JA })
        vm.update(DEMO)
        assertFalse(vm.state.value.installed.single { it.id == DEMO }.updateAvailable)
        vm.setPreferred(DEMO_JA)
        assertEquals(DEMO_JA, vm.state.value.installed.first().id)
        vm.uninstall(DEMO_JA)
        assertFalse(vm.state.value.installed.any { it.id == DEMO_JA })
    }

    @Test
    fun `adding a bad list shows the error under the field`() = runTest {
        val vm = BrowseViewModel(testCore(main.dispatcher))
        vm.addList("not a url")
        assertNotNull(vm.state.value.addListError)
    }
}

class SourceViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `listing pages, search and filters`() = runTest {
        val vm = SourceViewModel(testCore(main.dispatcher), DEMO)
        val s = vm.state.value
        assertTrue(s.listings.isNotEmpty())
        assertEquals(s.listings.first().id, s.listingId)
        assertEquals(20, s.items.size)
        assertTrue(s.hasNext)
        vm.loadMore()
        assertEquals(40, vm.state.value.items.size)

        vm.setQuery("the")
        vm.search()
        assertTrue(vm.state.value.searching)
        assertTrue(vm.state.value.items.isNotEmpty())

        vm.setFilter(FilterValue.Check("completed", 1))
        vm.search()
        assertEquals(1, vm.state.value.activeFilterCount)
        vm.resetFilters()
        assertEquals(0, vm.state.value.activeFilterCount)
    }
}

class SearchViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `global search returns the demo source`() = runTest {
        val vm = SearchViewModel(testCore(main.dispatcher))
        vm.setQuery("the")
        vm.search()
        val s = vm.state.value
        assertFalse(s.searching)
        assertTrue(s.results.any { it.sourceId == DEMO && it.items.isNotEmpty() })
    }
}

class TitleAndHistoryTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `open, add to library with folders, history`() = runTest {
        val core = testCore(main.dispatcher)
        val key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        val vm = TitleViewModel(core, DEMO, key)
        assertNotNull(vm.state.value.details)
        assertTrue(vm.state.value.rows.isNotEmpty())
        assertNull(vm.state.value.titleId)

        vm.onLibraryButton() // no default folder: ask
        assertTrue(vm.state.value.pickingFolders)
        val reading = vm.state.value.folders.first().id
        vm.confirmFolders(setOf(reading))
        assertNotNull(vm.state.value.titleId)
        assertEquals(listOf(reading), core.titleFolders(vm.state.value.titleId!!))

        val history = HistoryViewModel(core)
        assertEquals(key, history.state.value.entries.single().key)
        history.remove(history.state.value.entries.single().id)
        assertTrue(history.state.value.entries.isEmpty())

        vm.removeFromLibrary()
        assertNull(vm.state.value.titleId)
    }

    @Test
    fun `default folder skips the picker`() = runTest {
        val core = testCore(main.dispatcher)
        val folder = core.createFolder("Weekend")
        core.setSettings(core.settings().copy(defaultFolderId = folder.id))
        val key = core.browse(DEMO, null, null, emptyList(), 1).items[1].key
        val vm = TitleViewModel(core, DEMO, key)
        vm.onLibraryButton()
        assertFalse(vm.state.value.pickingFolders)
        assertEquals(listOf(folder.id), core.titleFolders(vm.state.value.titleId!!))
    }

    @Test
    fun `incognito records nothing`() = runTest {
        val core = testCore(main.dispatcher)
        core.setSettings(core.settings().copy(incognito = true))
        val key = core.browse(DEMO, null, null, emptyList(), 1).items.first().key
        TitleViewModel(core, DEMO, key)
        val history = HistoryViewModel(core)
        assertTrue(history.state.value.incognito)
        assertTrue(history.state.value.entries.isEmpty())
    }
}
