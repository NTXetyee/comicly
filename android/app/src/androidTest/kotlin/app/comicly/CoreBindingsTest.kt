package app.comicly

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.CoverTitle
import app.comicly.core.EventListener
import app.comicly.core.FilterKind
import app.comicly.core.SearchListener
import app.comicly.core.SourceResults
import app.comicly.core.Theme
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs on the device against the minified build (testBuildType = "minified"): every path that
 * reaches JNA/UniFFI by reflection or from native code — records, enums, sealed errors, sealed
 * filter kinds, maps, byte arrays and both callback interfaces.
 */
@RunWith(AndroidJUnit4::class)
class CoreBindingsTest {
    private fun openCore(): Core {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "core-test-${System.nanoTime()}").apply { mkdirs() }
        return Core(CoreConfig(dataDir = dir.absolutePath, demoSources = true))
    }

    @Test
    fun eventsSettingsAndErrors() {
        val core = openCore()
        val events = CopyOnWriteArrayList<CoreEvent>()
        core.subscribe(object : EventListener {
            override fun onEvent(event: CoreEvent) {
                events += event
            }
        })
        val folder = core.createFolder("Weekend")
        assertTrue(events.contains(CoreEvent.FOLDERS_CHANGED))

        try {
            core.createFolder("weekend")
            fail("duplicate folder accepted")
        } catch (e: CoreException.DuplicateName) {
            // typed error lifted through the FFI
        }

        val s = core.settings()
        core.setSettings(s.copy(theme = Theme.LIGHT, coverTitle = CoverTitle.HIDDEN, defaultFolderId = folder.id))
        val back = core.settings()
        assertEquals(Theme.LIGHT, back.theme)
        assertEquals(CoverTitle.HIDDEN, back.coverTitle)
        assertEquals(folder.id, back.defaultFolderId)
        assertTrue(events.contains(CoreEvent.SETTINGS_CHANGED))
        assertTrue(app.comicly.core.coreVersion().isNotBlank())
    }

    @Test
    fun sourcesBrowseTitleLibraryHistory() {
        val core = openCore()
        val demo = core.installedSources().first()
        assertTrue(core.sourceFilters(demo.id).any { it.kind is FilterKind.Sort })
        val page = core.browse(demo.id, core.sourceListings(demo.id).first().id, null, emptyList(), 1u)
        assertTrue(page.items.isNotEmpty())
        val first = page.items.first()
        val title = core.mangaWithChapters(demo.id, first.key)
        assertTrue(title.chapters.isNotEmpty())
        val request = core.imageRequest(demo.id, title.details.coverUrl!!)
        assertTrue(request.url.isNotEmpty())
        request.headers.size // Map<String, String> round trip
        core.recordOpened(demo.id, first.key)
        val id = core.addToLibrary(demo.id, first.key, emptyList())
        assertTrue(core.library(null).any { it.titleId == id })
        assertEquals(first.key, core.history(10u, 0u).first().key)
        val pages = core.pages(demo.id, first.key, title.chapters.first())
        assertTrue(pages.isNotEmpty())
    }

    @Test
    fun streamingSearchCallsBack() {
        val core = openCore()
        val seen = CopyOnWriteArrayList<SourceResults>()
        val all = core.globalSearchStreaming(
            "the",
            object : SearchListener {
                override fun onSourceResults(results: SourceResults) {
                    seen += results
                }
            },
        )
        assertTrue(all.isNotEmpty())
        assertTrue("listener called from worker threads", seen.isNotEmpty())
        assertTrue(all.first().items.isNotEmpty())
    }

    @Test
    fun sideloadRejectsGarbage() {
        val core = openCore()
        try {
            core.installSourcePackage(byteArrayOf(1, 2, 3))
            fail("garbage package accepted")
        } catch (e: CoreException) {
            // InvalidPackage (or similar) lifted through the FFI with a ByteArray argument
        }
    }
}
