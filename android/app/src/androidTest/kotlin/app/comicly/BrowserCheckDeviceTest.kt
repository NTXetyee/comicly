package app.comicly

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.comicly.ui.browser.open
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The in-app browser (B6) with the device's own WebView and a small site on the device. */
@RunWith(AndroidJUnit4::class)
class BrowserCheckDeviceTest {
    private class Answer(val status: Int, val title: String, val mitigated: Boolean = false)

    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var site: (String) -> Answer
    private var web: WebView? = null

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) runCatching {
                server.accept().use { socket ->
                    val path = socket.getInputStream().bufferedReader().readLine()?.split(' ')?.getOrNull(1) ?: return@use
                    val answer = if (path == "/favicon.ico") Answer(404, "") else site(path).also { asked += path }
                    val body = "<html><head><title>${answer.title}</title></head><body>${answer.title}</body></html>".toByteArray()
                    val mitigated = if (answer.mitigated) "cf-mitigated: challenge\r\n" else ""
                    val head = "HTTP/1.1 ${answer.status} X\r\nContent-Type: text/html\r\nContent-Length: ${body.size}\r\n${mitigated}Connection: close\r\n\r\n"
                    socket.getOutputStream().run { write(head.toByteArray()); write(body); flush() }
                }
            }
        }
    }

    private fun onMain(block: () -> Unit) = InstrumentationRegistry.getInstrumentation().runOnMainSync(block)

    private fun open(path: String): CountDownLatch {
        val passed = CountDownLatch(1)
        onMain {
            web = WebView(InstrumentationRegistry.getInstrumentation().targetContext).apply {
                open("http://127.0.0.1:${server.localPort}$path", onPassed = passed::countDown)
            }
        }
        return passed
    }

    @After
    fun close() {
        onMain { web?.destroy() }
        server.close()
    }

    @Test
    fun a_check_stays_open_until_the_site_is_there() {
        var solved = false
        site = { if (solved) Answer(200, "Site") else Answer(403, "Bir dakika", mitigated = true) }
        val passed = open("/title/1")
        assertFalse("a check isn't the site", passed.await(4, TimeUnit.SECONDS))
        assertEquals("the check's own page stays", listOf("/title/1"), asked.toList())
        solved = true
        onMain { web?.reload() }
        assertTrue(passed.await(10, TimeUnit.SECONDS))
    }

    @Test
    fun a_data_address_goes_to_the_front_page() {
        site = { if (it == "/") Answer(200, "Site") else Answer(405, "") }
        assertTrue(open("/api/browse").await(10, TimeUnit.SECONDS))
        assertEquals(listOf("/api/browse", "/"), asked.toList())
    }

    @Test
    fun a_front_page_that_fails_too_is_not_loaded_in_circles() {
        site = { Answer(405, "") }
        assertFalse(open("/api/browse").await(4, TimeUnit.SECONDS))
        assertEquals(listOf("/api/browse", "/"), asked.toList())
    }
}
