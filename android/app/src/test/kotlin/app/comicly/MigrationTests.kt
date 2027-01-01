package app.comicly

import app.comicly.core.CoreEvent
import app.comicly.core.MigrationCandidate
import app.comicly.data.CoreGateway
import app.comicly.ui.library.LibraryViewModel
import app.comicly.ui.library.Membership
import app.comicly.ui.migration.Candidate
import app.comicly.ui.migration.ChangeSourceViewModel
import app.comicly.ui.migration.MoveStep
import app.comicly.ui.migration.MoveTitlesViewModel
import app.comicly.ui.migration.clearMatch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Adds the demo title [query] finds, with [read] of its oldest chapters read. */
private suspend fun add(core: CoreGateway, query: String, source: String = DEMO, read: Int = 0, folders: List<Long> = emptyList()): Long {
    val item = core.browse(source, null, query, emptyList(), 1).items.first()
    val chapters = core.mangaWithChapters(source, item.key).chapters
    val id = core.addToLibrary(source, item.key, folders)
    if (read > 0) core.call { markRead(source, item.key, chapters.takeLast(read).map { it.key }, true) }
    core.recordOpened(source, item.key)
    return id
}

class ClearMatchTest {
    private fun match(source: String, key: String, score: Double) =
        Candidate(MigrationCandidate(source, key, key, null, score, null), source, null)

    @Test
    fun `only a match well ahead of its source's others is suggested`() {
        val clear = match("a", "Blade", 1.0)
        assertEquals(clear, listOf(clear, match("a", "Blade Runner", 0.7)).clearMatch())
        assertNull(listOf(clear, match("a", "Blade (Colored)", 0.95)).clearMatch())
        assertNull(listOf(match("a", "Blades", 0.89)).clearMatch())
        assertNull(emptyList<Candidate>().clearMatch())
    }

    @Test
    fun `the same title on two sources is no doubt`() {
        val first = match("a", "Blade", 1.0)
        assertEquals(first, listOf(first, match("b", "Blade", 1.0)).clearMatch())
        // The first source is unsure, the second isn't.
        val sure = match("b", "Blade", 0.98)
        assertEquals(sure, listOf(first, match("a", "Blade II", 0.99), sure).clearMatch())
    }
}

class ChangeSourceViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `with one source there is nowhere to go`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = ChangeSourceViewModel(core, add(core, "crimson"))
        vm.start()
        val s = vm.state.value
        assertTrue(s.noOtherSource)
        assertFalse(s.searching)
        assertTrue(s.candidates.isEmpty())
        assertEquals("Demo", s.currentName)
    }

    @Test
    fun `candidates from the other source, then progress, folders and history move`() = runTest {
        val core = testCore(main.dispatcher)
        val folder = core.createFolder("Weekend")
        val id = add(core, "crimson", read = 3, folders = listOf(folder.id))
        core.installSource(DEMO_JA)
        val vm = ChangeSourceViewModel(core, id)
        vm.start()
        val s = vm.state.value
        assertFalse(s.searching)
        assertTrue(s.candidates.isNotEmpty() && s.candidates.size <= 6)
        assertTrue(s.candidates.all { it.match.sourceId == DEMO_JA && it.language == "ja" && (it.chapters ?: 0) > 0 })
        assertEquals(s.candidates.map { it.match.score }.sortedDescending(), s.candidates.map { it.match.score })
        assertTrue(s.currentChapters!! > 0)
        // Nothing is a clear match, so nothing is picked for the user.
        assertNull(s.selected)
        assertFalse(s.canSwitch)

        val pick = s.candidates.first()
        vm.select(pick)
        assertTrue(vm.state.value.canSwitch)
        vm.switch()
        assertEquals(pick.id, vm.state.value.moved)
        assertNull(vm.state.value.error)

        val entry = core.library(null).single()
        assertEquals(DEMO_JA, entry.sourceId)
        assertEquals(pick.match.key, entry.key)
        assertTrue(folder.id in core.titleFolders(entry.titleId))
        assertEquals(3, core.call { chapterProgress(DEMO_JA, entry.key) }.count { it.read })
        assertEquals(DEMO_JA, core.history(10, 0).first().sourceId)
    }

    @Test
    fun `switches leave read chapters and folders behind`() = runTest {
        val core = testCore(main.dispatcher)
        val folder = core.createFolder("Weekend")
        val id = add(core, "crimson", read = 3, folders = listOf(folder.id))
        core.installSource(DEMO_JA)
        val vm = ChangeSourceViewModel(core, id)
        vm.start()
        vm.setKeepRead(false)
        vm.setKeepFolders(false)
        vm.select(vm.state.value.candidates.first())
        vm.switch()
        val entry = core.library(null).single()
        assertFalse(folder.id in core.titleFolders(entry.titleId))
        assertEquals(0, core.call { chapterProgress(DEMO_JA, entry.key) }.count { it.read })
    }

    @Test
    fun `another name with no match, and closing the sheet leaves the title alone`() = runTest {
        val core = testCore(main.dispatcher)
        val id = add(core, "crimson")
        core.installSource(DEMO_JA)
        val vm = ChangeSourceViewModel(core, id)
        vm.start()
        vm.setQuery("zzzz nothing")
        vm.submit()
        assertTrue(vm.state.value.candidates.isEmpty())
        assertFalse(vm.state.value.searching)
        assertFalse(vm.state.value.canSwitch)
        vm.switch()
        vm.reset()
        assertEquals(DEMO, core.library(null).single().sourceId)
        // Opened again it searches the title's own name.
        vm.start()
        assertTrue(vm.state.value.candidates.isNotEmpty())
        assertEquals("", vm.state.value.query)
    }
}

class MoveTitlesViewModelTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `search, correct one, skip one, move and sum up`() = runTest {
        val core = testCore(main.dispatcher)
        val folder = core.createFolder("Weekend")
        val crimson = add(core, "crimson", read = 2, folders = listOf(folder.id))
        val golden = add(core, "golden")
        val lunar = add(core, "lunar")
        core.installSource(DEMO_JA)
        val vm = MoveTitlesViewModel(core, listOf(crimson, golden, lunar))
        assertEquals(setOf(DEMO_JA), vm.state.value.targets)
        vm.searchAll()
        var s = vm.state.value
        assertEquals(MoveStep.REVIEW, s.step)
        assertFalse(s.searching)
        assertTrue(s.rows.all { it.candidates.isNotEmpty() && it.choice == null })
        assertEquals(0, s.toMove)

        for (id in listOf(crimson, golden)) {
            vm.correct(id)
            vm.choose(vm.state.value.correcting!!.candidates.first())
        }
        vm.correct(golden)
        vm.choose(null)
        s = vm.state.value
        assertNull(s.correction)
        assertEquals(1, s.toMove)

        vm.move()
        s = vm.state.value
        assertEquals(MoveStep.DONE, s.step)
        assertEquals(1, s.movedCount)
        assertNotNull(s.rows.single { it.titleId == crimson }.moved)
        assertTrue(s.rows.single { it.titleId == golden }.skipped)
        val library = core.library(null)
        assertEquals(1, library.count { it.sourceId == DEMO_JA })
        assertEquals(2, library.count { it.sourceId == DEMO })
        val moved = library.single { it.sourceId == DEMO_JA }
        assertTrue(folder.id in core.titleFolders(moved.titleId))
        assertEquals(2, core.call { chapterProgress(DEMO_JA, moved.key) }.count { it.read })
    }

    @Test
    fun `a title on the picked source already stays, and back returns to the sources`() = runTest {
        val core = testCore(main.dispatcher)
        val id = add(core, "crimson")
        val vm = MoveTitlesViewModel(core, listOf(id))
        vm.searchAll()
        assertTrue(vm.state.value.rows.single().alreadyThere)
        assertNull(vm.state.value.rows.single().choice)
        vm.move()
        assertEquals(MoveStep.REVIEW, vm.state.value.step)
        vm.backToPick()
        assertEquals(MoveStep.PICK, vm.state.value.step)
        assertTrue(vm.state.value.rows.single().candidates.isEmpty())
    }

    @Test
    fun `stop lets the current title finish and leaves the rest`() = runTest {
        val core = testCore(main.dispatcher)
        val ids = listOf(add(core, "crimson"), add(core, "golden"))
        core.installSource(DEMO_JA)
        val vm = MoveTitlesViewModel(core, ids)
        vm.searchAll()
        ids.forEach {
            vm.correct(it)
            vm.choose(vm.state.value.correcting!!.candidates.first())
        }
        // Heard while the first title is still being moved.
        core.addListener { if (it == CoreEvent.LibraryChanged && vm.state.value.step == MoveStep.MOVING) vm.stop() }
        vm.move()
        val s = vm.state.value
        assertEquals(MoveStep.DONE, s.step)
        assertEquals(1, s.movedCount)
        assertNull(s.rows.last().moved)
        assertEquals(listOf(DEMO, DEMO_JA), core.library(null).map { it.sourceId }.sorted())
    }

    @Test
    fun `another name in the correction finds other matches`() = runTest {
        val core = testCore(main.dispatcher)
        val id = add(core, "crimson")
        core.installSource(DEMO_JA)
        val vm = MoveTitlesViewModel(core, listOf(id))
        vm.searchAll()
        vm.correct(id)
        vm.setCorrectionQuery("golden")
        vm.searchCorrection()
        assertTrue(vm.state.value.correcting!!.candidates.all { "Golden" in it.match.title })
        vm.closeCorrection()
        assertNull(vm.state.value.correction)
        assertNull(vm.state.value.rows.single().choice)
    }
}

class SelectionNewFolderTest : CoreTest() {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `a folder made in the selection's sheet is ticked and saved`() = runTest {
        val core = testCore(main.dispatcher)
        val id = add(core, "crimson")
        val vm = LibraryViewModel(core)
        vm.toggle(id)
        vm.openFolders()
        val made = core.createFolder("Later")
        vm.addFolder(made)
        assertEquals(Membership.ALL, vm.state.value.folderChoices!!.single { it.folder.id == made.id }.chosen)
        vm.applyFolders()
        assertTrue(made.id in core.titleFolders(id))
    }
}
