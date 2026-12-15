package app.comicly

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Live check against a real source (network). Comicly names no sources (owner decision 21), so the
 * list and source come from the environment or system properties, and the test is skipped without them:
 *   COMICLY_LIVE_LIST    source list URL
 *   COMICLY_LIVE_SOURCE  source id (or part of its name) in that list
 *   COMICLY_LIVE_QUERY   optional search text; otherwise the first listing is used
 *   COMICLY_LIVE_CHAPTERS optional expected chapter count of the first result
 * Run: COMICLY_LIVE_LIST=… COMICLY_LIVE_SOURCE=… ./gradlew testMinifiedUnitTest -Pcomicly.live=true --tests '*LiveSourceTest*' (task testMinifiedUnitTest)
 */
class LiveSourceTest {
    private fun setting(name: String): String? = (System.getenv(name) ?: System.getProperty(name))?.takeIf { it.isNotBlank() }

    @Test
    fun installsBrowsesAndAddsATitle() = runBlocking {
        val list = setting("COMICLY_LIVE_LIST")
        val wanted = setting("COMICLY_LIVE_SOURCE")
        assumeTrue("COMICLY_LIVE_LIST / COMICLY_LIVE_SOURCE not set", list != null && wanted != null)

        val core = testCore()
        if (core.sourceLists().none { it.url == list }) core.addSourceList(list!!)
        val lists = core.refreshSourceLists()
        println("LIVE: ${lists.size} list(s), errors=${lists.mapNotNull { it.error }}")
        val source = core.availableSources().first { it.id == wanted || it.name.contains(wanted!!, ignoreCase = true) }
        core.installSource(source.id)
        println("LIVE: installed v${source.version}")

        val query = setting("COMICLY_LIVE_QUERY")
        val listing = if (query == null) core.sourceListings(source.id).firstOrNull()?.id else null
        val page = core.browse(source.id, listing, query, emptyList(), 1)
        println("LIVE: page 1 has ${page.items.size} items")
        val first = page.items.first()
        val title = core.mangaWithChapters(source.id, first.key)
        println("LIVE: first result has ${title.chapters.size} chapters, cover=${title.details.coverUrl != null}")
        setting("COMICLY_LIVE_CHAPTERS")?.toIntOrNull()?.let { assertTrue("chapters", title.chapters.size == it) }
        assertTrue(title.chapters.isNotEmpty())

        core.recordOpened(source.id, first.key)
        val id = core.addToLibrary(source.id, first.key, emptyList())
        assertTrue(core.library(null).any { it.titleId == id })
        assertTrue(core.history(10, 0).first().key == first.key)
        println("LIVE: library and history OK")
    }
}
