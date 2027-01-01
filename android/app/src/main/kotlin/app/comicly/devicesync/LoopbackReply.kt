package app.comicly.devicesync

import android.text.Html
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * Takes the browser's answer after a Google sign-in: Google sends Comicly's kind of client back to an address on
 * the device itself (127.0.0.1) and doesn't allow links like `comicly:`. Only this device can reach it, and it
 * closes with the answer.
 */
class LoopbackReply : Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val address = "http://127.0.0.1:${server.localPort}/"

    /** The whole address the browser came back with. [done] is what the page there says. */
    suspend fun await(done: String): String = withContext(Dispatchers.IO) {
        // accept() doesn't end with the coroutine, only with its socket.
        server.soTimeout = 500
        while (true) {
            ensureActive()
            val client = try {
                server.accept()
            } catch (_: java.net.SocketTimeoutException) {
                continue
            }
            val path = try {
                runInterruptible { client.use { answer(it, done) } }
            } catch (_: IOException) {
                // Browsers open spare connections and say nothing on them.
                null
            }
            if (path != null) return@withContext address.trimEnd('/') + path
        }
        @Suppress("UNREACHABLE_CODE")
        error("")
    }

    private fun answer(client: Socket, done: String): String? {
        client.soTimeout = 5_000
        val path = readPath(client)
        val ours = path != null && path.startsWith("/?") && ("code=" in path || "error=" in path)
        val page = if (!ours) "" else """<!doctype html><meta charset=utf-8><meta name=viewport content="width=device-width"><meta name=color-scheme content="light dark"><title>Comicly</title><body style="font:18px system-ui;display:grid;place-items:center;height:90vh;text-align:center"><p>${Html.escapeHtml(done)}</p>"""
        val bytes = page.toByteArray()
        val head = "HTTP/1.1 ${if (ours) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\n" +
            "Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        client.getOutputStream().apply {
            write(head.toByteArray())
            write(bytes)
            flush()
        }
        return path.takeIf { ours }
    }

    /** Reads the whole head: closing on a browser that is still sending would show it an error page. */
    private fun readPath(client: Socket): String? {
        val text = StringBuilder()
        val input = client.getInputStream()
        val buffer = ByteArray(4096)
        while (text.length < MAX_LENGTH && "\r\n\r\n" !in text) {
            val n = input.read(buffer)
            if (n < 0) break
            text.append(String(buffer, 0, n, Charsets.ISO_8859_1))
        }
        val first = text.lineSequence().firstOrNull()?.trim()?.split(' ') ?: return null
        return if (first.size == 3 && first[0] == "GET") first[1] else null
    }

    override fun close() = server.close()

    private companion object {
        const val MAX_LENGTH = 16 * 1024
    }
}
