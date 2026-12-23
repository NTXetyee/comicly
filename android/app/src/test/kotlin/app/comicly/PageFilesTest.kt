package app.comicly

import app.comicly.core.Page
import app.comicly.data.HttpPageFetcher
import app.comicly.data.PageException
import app.comicly.data.PageFetcher
import app.comicly.data.PageFiles
import app.comicly.data.WebSessionData
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0, 1, 2, 3)

private fun page(url: String, headers: Map<String, String> = emptyMap()) = Page(0u, url, null, headers, null, null)

class PageFilesTest {
    private val dir: File = Files.createTempDirectory("pages").toFile()

    @After fun clean() { dir.deleteRecursively() }

    @Test
    fun `loads a page once, keeps it, and loads it again after evicting it`() = runTest {
        var loads = 0
        val files = PageFiles(dir, { _, _, into -> loads++; into.writeBytes(PNG) }, UnconfinedTestDispatcher(testScheduler))
        val page = page("https://example.org/1.png")
        assertNull(files.existing(page))
        assertArrayEquals(PNG, files.get(page).readBytes())
        files.get(page)
        assertEquals(1, loads)
        files.evict(page)
        files.get(page)
        assertEquals(2, loads)
    }

    @Test
    fun `requests for the same page share one download`() = runTest {
        val go = CompletableDeferred<Unit>()
        var loads = 0
        val files = PageFiles(dir, { _, _, into -> loads++; go.await(); into.writeBytes(PNG) }, UnconfinedTestDispatcher(testScheduler))
        val page = page("https://example.org/1.png")
        // Unconfined: both are asked for, and waiting, before the download is let through.
        val both = List(2) { async(UnconfinedTestDispatcher(testScheduler)) { files.get(page) } }
        assertEquals(1, loads)
        go.complete(Unit)
        assertEquals(both[0].await(), both[1].await())
        assertEquals(1, loads)
    }

    @Test
    fun `the page on screen goes before preloading, and stale preloads are dropped`() = runTest {
        val started = mutableListOf<String>()
        val go = CompletableDeferred<Unit>()
        val files = PageFiles(dir, { url, _, into -> started += url.substringAfterLast('/'); go.await(); into.writeBytes(PNG) }, UnconfinedTestDispatcher(testScheduler))
        fun pages(range: IntRange) = range.map { page("https://example.org/$it") }
        files.prefetch(pages(1..8))
        assertEquals(listOf("1", "2", "3", "4"), started)
        val shown = async(UnconfinedTestDispatcher(testScheduler)) { files.get(page("https://example.org/8")) }
        assertEquals("8", started.last())
        files.prefetch(pages(20..21))
        go.complete(Unit)
        shown.await()
        assertEquals(listOf("1", "2", "3", "4", "8", "20", "21"), started)
    }

    @Test
    fun `an answer that is no image fails, and can be asked for again`() = runTest {
        var html = true
        val files = PageFiles(dir, { _, _, into -> into.writeBytes(if (html) "<html>not here</html>".toByteArray() else PNG) }, UnconfinedTestDispatcher(testScheduler))
        val page = page("https://example.org/1.png")
        try {
            files.get(page)
            fail("HTML is no page")
        } catch (_: PageException) {
        }
        html = false
        assertTrue(files.get(page).exists())
        assertEquals(1, dir.listFiles()!!.size)
    }

    @Test
    fun `downloaded pages are read from their own file`() = runTest {
        val file = File(dir, "Chapter 1 äö").apply { writeBytes(PNG) }
        val files = PageFiles(File(dir, "cache"), PageFetcher { _, _, _ -> fail("No download for a file") }, UnconfinedTestDispatcher(testScheduler))
        assertEquals(file, files.get(page(file.toURI().toString())))
        assertEquals(file, files.get(page("file://${file.path}")))
        files.evict(page(file.toURI().toString()))
        assertTrue(file.exists())
    }

    @Test
    fun `keeps to its budget by dropping what was used longest ago`() = runTest {
        val files = PageFiles(dir, { _, _, into -> into.writeBytes(PNG + ByteArray(985)) }, UnconfinedTestDispatcher(testScheduler), budget = 5_000)
        val pages = (1..6).map { page("https://example.org/$it") }
        pages.take(5).forEachIndexed { i, page -> files.get(page).setLastModified(1_000_000L + i * 1000) }
        files.get(pages[5])
        assertNull(files.existing(pages[0]))
        assertTrue(files.existing(pages[4]) != null && files.existing(pages[5]) != null)
        assertTrue(dir.listFiles()!!.sumOf { it.length() } <= 5_000)
    }
}

/** The page loader against a local server that behaves like image hosts do. */
class HttpPageFetcherTest {
    private val asked = CopyOnWriteArrayList<Map<String, String>>()
    private var answer: (HttpExchange) -> Unit = { it.reply(200, PNG) }
    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
        createContext("/") { exchange ->
            asked += exchange.requestHeaders.entries.associate { it.key.lowercase() to it.value.joinToString() }
            answer(exchange)
        }
        start()
    }
    private val url = "http://${server.address.hostString}:${server.address.port}/page.png"
    private val into = File.createTempFile("page", null)

    @After fun stop() {
        server.stop(0)
        into.delete()
    }

    private fun HttpExchange.reply(code: Int, body: ByteArray, vararg headers: Pair<String, String>) {
        headers.forEach { (name, value) -> responseHeaders.add(name, value) }
        sendResponseHeaders(code, body.size.toLong())
        responseBody.use { it.write(body) }
    }

    @Test
    fun `sends the source's headers, and says it is Comicly when the source doesn't say otherwise`() = runTest {
        HttpPageFetcher({ null }).fetch(url, mapOf("Referer" to "https://example.org/"), into)
        assertArrayEquals(PNG, into.readBytes())
        assertEquals("https://example.org/", asked.single()["referer"])
        assertTrue(asked.single()["user-agent"]!!.startsWith("Comicly/"))
    }

    @Test
    fun `a host that refuses the source's browser name is asked once more as Comicly`() = runTest {
        answer = { if (it.requestHeaders.getFirst("User-Agent").startsWith("Mozilla")) it.reply(403, ByteArray(0)) else it.reply(200, PNG) }
        HttpPageFetcher({ null }).fetch(url, mapOf("User-Agent" to "Mozilla/5.0", "Referer" to "https://example.org/"), into)
        assertEquals(2, asked.size)
        assertEquals("https://example.org/", asked.last()["referer"])
    }

    @Test
    fun `a browser check is shown once and the page asked for again with its session`() = runTest {
        answer = {
            if (it.requestHeaders.getFirst("Cookie") == "pass=1; b=2") it.reply(200, PNG) else it.reply(403, "check".toByteArray(), "Server" to "cloudflare")
        }
        var shown = 0
        val fetcher = HttpPageFetcher({ shown++; WebSessionData(listOf("pass=1; Path=/", "b=2"), "Browser/1") })
        fetcher.fetch(url, mapOf("User-Agent" to "Mozilla/5.0", "cookie" to "old=1"), into)
        assertEquals(1, shown)
        assertEquals("Browser/1", asked.last()["user-agent"])
        assertArrayEquals(PNG, into.readBytes())
    }

    @Test
    fun `a host whose check was closed isn't asked again for a while`() = runTest {
        answer = { it.reply(200, "wait".toByteArray(), "cf-mitigated" to "challenge") }
        var shown = 0
        var now = 0L
        val fetcher = HttpPageFetcher({ shown++; null }, now = { now })
        suspend fun fails() = try {
            fetcher.fetch(url, emptyMap(), into)
            false
        } catch (_: PageException) {
            true
        }
        assertTrue(fails())
        assertTrue(fails())
        assertEquals(1, shown)
        now += 6 * 60_000
        assertTrue(fails())
        assertEquals(2, shown)
        assertFalse(into.readBytes().contentEquals(PNG))
    }
}
