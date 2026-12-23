package app.comicly

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A source list served from this machine, for more than the demo list has. */
class LocalList(private val lists: Map<String, String>) : AutoCloseable {
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            val body = lists[exchange.requestURI.path.removePrefix("/")]?.toByteArray()
            if (body == null) {
                exchange.sendResponseHeaders(404, -1)
            } else {
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.write(body)
            }
            exchange.close()
        }
        start()
    }

    fun url(path: String) = "http://127.0.0.1:${server.address.port}/$path"

    override fun close() = server.stop(0)

    companion object {
        fun list(name: String, vararg sources: String) = """{"name":"$name","sources":[${sources.joinToString(",")}]}"""

        fun source(id: String, name: String, lang: String, rating: Int = 0) =
            """{"id":"$id","name":"$name","version":1,"downloadURL":"$id.aix","languages":["$lang"],"contentRating":$rating}"""
    }
}

/** A source file the core accepts (it isn't run until the source is opened). */
fun sourcePackage(id: String, name: String, version: Int = 1): ByteArray {
    val out = ByteArrayOutputStream()
    ZipOutputStream(out).use { zip ->
        zip.putNextEntry(ZipEntry("Payload/source.json"))
        zip.write("""{"info":{"id":"$id","name":"$name","version":$version,"languages":["en"]}}""".toByteArray())
        zip.putNextEntry(ZipEntry("Payload/main.wasm"))
        // The smallest module the runtime accepts: one memory, exported.
        zip.write(
            "\u0000asm\u0001\u0000\u0000\u0000\u0005\u0003\u0001\u0000\u0001\u0007\u000A\u0001\u0006memory\u0002\u0000".toByteArray(Charsets.ISO_8859_1),
        )
    }
    return out.toByteArray()
}
