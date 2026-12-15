package app.comicly

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Ignore
import org.junit.Test

/**
 * Live check against the real MangaDex source from the Comicly sources list (network).
 * Ignored in CI because it depends on MangaDex being up; run it with -Pcomicly.live=true
 * (see app/build.gradle.kts), which drops the filter that skips it.
 */
class LiveMangaDexTest {
    @Test
    @Ignore("Network: run with ./gradlew testDebugUnitTest -Pcomicly.live=true --tests '*LiveMangaDexTest*'")
    fun installsMangaDexAndFindsTheTitle() = runBlocking { runLive() }
}

/** Shared with [LiveMangaDexRunner] so CI can run it on demand. */
fun runLive() = runBlocking {
    val core = testCore()
    // The Comicly sources list is the pre-added official one: refresh it (add it if a build lacks it).
    if (core.sourceLists().none { it.url == LIST }) core.addSourceList(LIST)
    val lists = core.refreshSourceLists()
    println("LIVE: lists ${lists.map { "${it.name}: ${it.sourceCount} sources, error=${it.error}" }}")
    val mangadex = core.availableSources().first { it.name.contains("MangaDex", ignoreCase = true) }
    println("LIVE: list ok, source ${mangadex.id} v${mangadex.version}")
    core.installSource(mangadex.id)
    val results = core.browse(mangadex.id, null, TITLE, emptyList(), 1)
    println("LIVE: search returned ${results.items.size} items: ${results.items.take(5).map { it.title }}")
    val hit = results.items.first { it.title.equals(TITLE, ignoreCase = true) }
    val title = core.mangaWithChapters(mangadex.id, hit.key)
    println("LIVE: '${title.details.title}' has ${title.chapters.size} chapters, cover=${title.details.coverUrl != null}")
    assertTrue(title.details.coverUrl != null)
    assertEquals(14, title.chapters.size)
    core.recordOpened(mangadex.id, hit.key)
    val id = core.addToLibrary(mangadex.id, hit.key, emptyList())
    assertTrue(core.library(null).any { it.titleId == id })
    assertEquals(hit.key, core.history(10, 0).first().key)
    println("LIVE: added to library and history OK")
}

private const val LIST = "https://raw.githubusercontent.com/NTXetyee/comicly-sources/main/index.min.json"
private const val TITLE = "I Met the Male Lead in Prison"

/** Not ignored, but only included when -Pcomicly.live=true (see build.gradle.kts). */
class LiveMangaDexRunner {
    @Test
    fun live() {
        runLive()
    }
}
