package app.comicly

import app.comicly.core.FilterValue
import app.comicly.ui.browse.BrowseViewModel
import app.comicly.ui.browse.SourceFile
import app.comicly.ui.browse.SourceViewModel
import app.comicly.ui.common.UiText
import app.comicly.ui.search.SearchScope
import app.comicly.ui.search.SearchViewModel
import app.comicly.ui.search.sourceError
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BrowseFiltersTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `find, language and 18+ narrow the available sources, and lists are named when several`() = runTest {
        val core = testCore(main.dispatcher)
        val json = LocalList.list(
            "Extra",
            LocalList.source("test.alpha", "Alpha", "fr"),
            LocalList.source("test.beta", "Beta", "de", rating = 2),
        )
        LocalList(mapOf("index.json" to json)).use { server ->
            val vm = BrowseViewModel(core)
            vm.addList(server.url("index.json"))
            assertNull(vm.state.value.addListError)
            val state = vm.state.value
            assertEquals(2, state.lists.size)
            assertEquals("Extra", state.listName(state.available.first { it.id == "test.alpha" }))
            assertEquals(listOf("de", "fr", "ja"), state.languages)
            vm.setQuery("ALP")
            assertEquals(listOf("Alpha"), vm.state.value.shownAvailable.map { it.name })
            vm.setQuery("")
            vm.setShowNsfw(false)
            assertFalse(vm.state.value.shownAvailable.any { it.id == "test.beta" })
            vm.setShowNsfw(true)
            vm.setLanguage("de")
            assertEquals(listOf("Beta"), vm.state.value.shownAvailable.map { it.name })
        }
    }

    @Test
    fun `a list that can't be fetched is an error under the field, and an empty address says so`() = runTest {
        val vm = BrowseViewModel(testCore(main.dispatcher))
        vm.addList("  ")
        assertEquals(R.string.lists_paste_first, vm.state.value.addListError)
        LocalList(emptyMap()).use { vm.addList(it.url("gone.json")) }
        assertEquals(R.string.error_network, vm.state.value.addListError)
    }

    @Test
    fun `several files give one summary, and a bad one doesn't stop the rest`() = runTest {
        val vm = BrowseViewModel(testCore(main.dispatcher))
        val good = SourceFile("one.aix") { sourcePackage("test.one", "One") }
        val bad = SourceFile("broken.aix") { byteArrayOf(1, 2, 3) }
        val other = SourceFile("two.aix") { sourcePackage("test.two", "Two") }
        vm.installPackages(listOf(good, bad, other))
        val summary = vm.state.value.installSummary!!
        assertEquals(2, summary.installed)
        assertEquals(listOf("broken.aix"), summary.failures.map { it.first })
        assertTrue(vm.state.value.installed.any { it.id == "test.one" })
        assertFalse("package" in vm.state.value.busy)
        vm.installPackages(listOf(good))
        assertEquals(1, vm.state.value.installSummary!!.reinstalled)
        // The next action takes the summary away.
        vm.uninstall("test.one")
        assertNull(vm.state.value.installSummary)
    }
}

class SourcePageTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `opening with a query searches, a listing clears it`() = runTest {
        val vm = SourceViewModel(testCore(main.dispatcher), DEMO, "Crimson")
        assertTrue(vm.state.value.searching)
        assertTrue(vm.state.value.items.isNotEmpty())
        assertTrue(vm.state.value.items.all { it.title.contains("Crimson") })
        vm.selectListing(vm.state.value.listings.first().id)
        assertEquals("", vm.state.value.query)
        assertFalse(vm.state.value.searching)
    }

    @Test
    fun `a filter at its default is not counted, and library marks follow`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = SourceViewModel(core, DEMO)
        val sort = vm.state.value.filters.firstNotNullOfOrNull { it.kind as? app.comicly.core.FilterKind.Sort }
        assertNotNull(sort)
        val id = vm.state.value.filters.first { it.kind is app.comicly.core.FilterKind.Sort }.id
        vm.setFilter(FilterValue.Sort(id, 1, sort!!.defaultAscending))
        assertEquals(1, vm.state.value.activeFilterCount)
        vm.setFilter(FilterValue.Sort(id, sort.defaultIndex ?: 0, sort.defaultAscending))
        assertEquals(0, vm.state.value.activeFilterCount)

        val first = vm.state.value.items.first()
        assertNull(first.inLibrary)
        val titleId = core.addToLibrary(DEMO, first.key, emptyList())
        assertEquals(titleId, vm.state.value.items.first().inLibrary)
        core.removeFromLibrary(titleId)
        assertNull(vm.state.value.items.first().inLibrary)
    }

    @Test
    fun `nothing found`() = runTest {
        val vm = SourceViewModel(testCore(main.dispatcher), DEMO)
        vm.setQuery("zzzz")
        vm.search()
        assertTrue(vm.state.value.items.isEmpty())
        assertFalse(vm.state.value.loading)
        assertNull(vm.state.value.error)
    }
}

class SearchTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `library matches and sources, then a new query replaces both`() = runTest {
        val core = testCore(main.dispatcher)
        val manga = core.browse(DEMO, null, null, emptyList(), 1).items.first()
        core.addToLibrary(DEMO, manga.key, emptyList())
        val vm = SearchViewModel(core)
        vm.setQuery(manga.title.uppercase())
        vm.search()
        assertEquals(listOf(manga.key), vm.state.value.library.map { it.key })
        assertFalse(vm.state.value.searching)
        vm.setScope(SearchScope.LIBRARY)
        vm.setQuery("zzzz")
        vm.search()
        assertEquals("zzzz", vm.state.value.searched)
        assertTrue(vm.state.value.library.isEmpty())
        assertTrue(vm.state.value.results.all { it.nothing })
        vm.setQuery("")
        assertEquals("", vm.state.value.searched)
        assertEquals(SearchScope.LIBRARY, vm.state.value.scope)
    }

    @Test
    fun `source errors are put in the user's words`() {
        assertEquals(UiText.res(R.string.search_source_check), sourceError("https://example.invalid/check"))
        assertEquals(UiText.res(R.string.search_source_unreachable), sourceError("network error: timed out"))
        assertEquals(UiText.res(R.string.error_source), sourceError("source error: unreachable code"))
    }
}
