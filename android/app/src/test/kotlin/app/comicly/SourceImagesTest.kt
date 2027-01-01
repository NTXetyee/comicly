package app.comicly

import app.comicly.core.ImageRequest
import app.comicly.data.SourceImages
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers get their source's address and headers on the way to the network. */
class SourceImagesTest {
    private val asked = mutableListOf<Map<String, String>>()
    private var answer: (agent: String) -> Int = { 200 }
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            asked += exchange.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.first() } + ("path" to exchange.requestURI.path)
            exchange.sendResponseHeaders(answer(exchange.requestHeaders.getFirst("User-Agent").orEmpty()), -1)
            exchange.close()
        }
        start()
    }
    private val base = "http://127.0.0.1:${server.address.port}"

    @After fun stop() = server.stop(0)

    private fun load(sign: (String, String) -> ImageRequest): Int =
        OkHttpClient.Builder().addInterceptor(SourceImages(sign)).build()
            .newCall(Request.Builder().url("$base/cover").header(SourceImages.SOURCE, "some.source").build())
            .execute().use { it.code }

    @Test
    fun `the source's address and headers are used, and its name stays here`() {
        val code = load { source, url ->
            assertEquals("some.source" to "$base/cover", source to url)
            ImageRequest("$base/signed", mapOf("Referer" to "https://example.org/"))
        }
        assertEquals(200, code)
        assertEquals("/signed", asked.single()["path"])
        assertEquals("https://example.org/", asked.single()["referer"])
        assertTrue(SourceImages.SOURCE.lowercase() !in asked.single())
    }

    @Test
    fun `a host that turns away the source's browser is asked once more as Comicly`() {
        answer = { if (it.startsWith("Mozilla")) 403 else 200 }
        assertEquals(200, load { _, url -> ImageRequest(url, mapOf("User-Agent" to "Mozilla/5.0")) })
        assertEquals(2, asked.size)
        asked.clear()
        answer = { 403 }
        assertEquals(403, load { _, url -> ImageRequest(url, mapOf("User-Agent" to "Mozilla/5.0")) })
        assertEquals(2, asked.size)
    }

    @Test
    fun `a source that can't answer leaves the plain address`() {
        assertEquals(200, load { _, _ -> throw IllegalStateException() })
        assertEquals("/cover", asked.single()["path"])
    }
}
