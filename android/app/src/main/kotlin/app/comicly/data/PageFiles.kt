package app.comicly.data

import android.content.Context
import app.comicly.BuildConfig
import app.comicly.core.Page
import app.comicly.files.OwnPages
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** Why a page image couldn't be loaded. */
class PageException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Loads a page's image into a file. Throws [PageException] when the answer is no image. */
fun interface PageFetcher {
    suspend fun fetch(url: String, headers: Map<String, String>, into: File)
}

/**
 * Reader page images as files: a downloaded page's own file, or one in the cache folder that the
 * page is loaded into. Requests for the same page share one download. The page on screen
 * ([get]) goes before pages loaded ahead ([prefetch]).
 */
class PageFiles(
    private val dir: File,
    private val fetcher: PageFetcher,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val budget: Long = 512L * 1024 * 1024,
) {
    private class Load(val page: Page, var urgent: Boolean) {
        val result = CompletableDeferred<File>()
        var job: Job? = null
    }

    private val scope = CoroutineScope(SupervisorJob() + io)
    private val lock = Any()
    private val loads = LinkedHashMap<String, Load>()
    private var cacheSize = -1L

    /** The page's file, loading it first if needed. */
    suspend fun get(page: Page): File {
        existing(page)?.let { return it }
        return enqueue(page, urgent = true).result.await()
    }

    /** The page's file if it needs no download. */
    fun existing(page: Page): File? {
        val url = page.url ?: return null
        localFile(url)?.let { return it }
        return cacheFile(url).takeIf { it.exists() }?.also { it.setLastModified(System.currentTimeMillis()) }
    }

    /** Loads [pages] ahead, in order. Pages asked for earlier that didn't start yet are dropped. */
    fun prefetch(pages: List<Page>) {
        val wanted = pages.mapNotNull { it.url }.toSet()
        synchronized(lock) {
            loads.values.filter { it.job == null && !it.urgent && it.page.url !in wanted }.forEach {
                loads.remove(it.page.url)
                it.result.cancel()
            }
        }
        pages.filter { it.url != null && existing(it) == null }.forEach { enqueue(it, urgent = false) }
    }

    /** Forgets the cached file, so the next [get] loads the page again. */
    fun evict(page: Page) {
        val url = page.url ?: return
        if (localFile(url) == null) cacheFile(url).delete()
    }

    private fun enqueue(page: Page, urgent: Boolean): Load {
        val url = requireNotNull(page.url)
        return synchronized(lock) {
            val load = loads.getOrPut(url) { Load(page, urgent) }
            load.urgent = load.urgent || urgent
            startMore()
            load
        }
    }

    /** Holding [lock]: starts waiting loads. Pages on screen may use two slots more than preloading. */
    private fun startMore() {
        while (true) {
            val active = loads.values.count { it.job != null }
            val next = loads.values.firstOrNull { it.job == null && it.urgent && active < PARALLEL + URGENT_EXTRA }
                ?: loads.values.firstOrNull { it.job == null && active < PARALLEL }
                ?: return
            next.job = scope.launch { run(next) }
        }
    }

    private suspend fun run(load: Load) {
        val url = requireNotNull(load.page.url)
        val outcome = runCatching {
            val target = cacheFile(url)
            dir.mkdirs()
            val part = File(dir, target.name + ".part")
            try {
                if (OwnPages.has(url)) part.outputStream().use { OwnPages.write(url, it) } else fetcher.fetch(url, load.page.headers, part)
                if (!looksLikeImage(part)) throw PageException("Not an image")
                if (!part.renameTo(target) && !target.exists()) throw PageException("Could not keep the page")
            } finally {
                part.delete()
            }
            trim(target)
            target
        }
        synchronized(lock) {
            loads.remove(url)
            startMore()
        }
        outcome.onSuccess { load.result.complete(it) }.onFailure { load.result.completeExceptionally(it) }
    }

    /** Drops the pages used longest ago once the cache is over its budget. */
    private fun trim(added: File) = synchronized(dir) {
        if (cacheSize < 0) cacheSize = dir.listFiles().orEmpty().sumOf { it.length() } else cacheSize += added.length()
        if (cacheSize <= budget) return@synchronized
        val files = dir.listFiles().orEmpty().filter { it != added && !it.name.endsWith(".part") }.sortedBy { it.lastModified() }
        cacheSize = files.sumOf { it.length() } + added.length()
        for (file in files) {
            // Below the budget by a margin, so this doesn't run for every page.
            if (cacheSize <= budget * 3 / 4) break
            val size = file.length()
            if (file.delete()) cacheSize -= size
        }
    }

    private fun cacheFile(url: String): File {
        val hash = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
        return File(dir, hash.joinToString("") { "%02x".format(it) })
    }

    companion object {
        private const val PARALLEL = 4
        private const val URGENT_EXTRA = 2

        /** Downloaded chapters come as file:// URLs. */
        fun localFile(url: String): File? =
            if (url.startsWith("file:")) runCatching { File(URI(url)) }.getOrElse { File(url.removePrefix("file://")) } else null

        private var shared: PageFiles? = null

        /** The app's page cache (its folder is the system's to clear when storage runs low). */
        fun of(context: Context, core: CoreGateway): PageFiles = synchronized(this) {
            shared ?: PageFiles(File(context.cacheDir, "pages"), HttpPageFetcher(core.challenges::pass, core.challenges::known)).also { shared = it }
        }

        /** JPEG, PNG, GIF, WebP, BMP, or AVIF/HEIF by their first bytes (hosts sometimes send HTML with 200). */
        fun looksLikeImage(file: File): Boolean = imageType(file) != null

        /** The MIME type by the file's first bytes, or null when it's no image. */
        fun imageType(file: File): String? {
            val b = ByteArray(12)
            if (runCatching { file.inputStream().use { DataInputStream(it).readFully(b) } }.isFailure) return null
            fun at(i: Int, text: String) = text.indices.all { b[i + it] == text[it].code.toByte() }
            return when {
                b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "image/jpeg"
                b[0] == 0x89.toByte() && at(1, "PNG") -> "image/png"
                at(0, "GIF") -> "image/gif"
                at(0, "RIFF") && at(8, "WEBP") -> "image/webp"
                at(0, "BM") -> "image/bmp"
                at(4, "ftypavi") -> "image/avif"
                at(4, "ftyp") -> "image/heif"
                else -> null
            }
        }
    }
}

/**
 * Loads page images with the source's headers. When the image host asks for a browser check (B6) it
 * is shown once, and this page and the later ones are asked for with that session; a host whose
 * check was closed isn't asked again for a while.
 */
class HttpPageFetcher(
    private val passCheck: suspend (url: String) -> WebSessionData?,
    /** The session of the last check passed for the URL's host. */
    private val known: (url: String) -> WebSessionData? = { null },
    private val client: Call.Factory = defaultClient,
    private val now: () -> Long = System::currentTimeMillis,
) : PageFetcher {
    private val declined = HashMap<String, Long>()

    override suspend fun fetch(url: String, headers: Map<String, String>, into: File) {
        // STUB (CORE_REQUESTS #17): a chapter's headers were made before a check passed meanwhile, so
        // the session goes in here; the core should hand out fresh ones. The headers as they are may
        // be the newer ones, and another page's check may have passed while this one was asked for.
        val tried = HashSet<WebSessionData?>()
        var answer = Answer.Challenge
        for (session in sequence { yield(known(url)); yield(null); yield(known(url)) }) {
            if (answer == Answer.Challenge && tried.add(session)) answer = send(url, withSession(headers, session), into)
        }
        if (answer == Answer.Ok) return
        if (answer == Answer.Challenge) {
            val session = pass(url) ?: throw PageException("The browser check was closed")
            if (send(url, withSession(headers, session), into) == Answer.Ok) return
        } else if (headers.keys.any { it.equals(USER_AGENT, ignoreCase = true) }) {
            // Some image hosts turn away a browser's user agent that a source sets: once more as Comicly.
            if (send(url, headers.filterKeys { !it.equals(USER_AGENT, ignoreCase = true) }, into) == Answer.Ok) return
        }
        throw PageException("The page was refused")
    }

    private suspend fun pass(url: String): WebSessionData? {
        val host = ChallengeGate.hostOf(url)
        synchronized(declined) { if ((declined[host] ?: 0) > now()) return null }
        return passCheck(url).also { if (it == null) synchronized(declined) { declined[host] = now() + DECLINED_MS } }
    }

    private enum class Answer { Ok, Refused, Challenge }

    private suspend fun send(url: String, headers: Map<String, String>, into: File): Answer {
        val request = runCatching {
            Request.Builder().url(url).apply {
                // OkHttp unpacks an answer only when it asked for the packing itself.
                headers.filterKeys { !it.equals("Accept-Encoding", ignoreCase = true) }
                    .forEach { (name, value) -> runCatching { header(name, value) } }
                if (headers.keys.none { it.equals(USER_AGENT, ignoreCase = true) }) header(USER_AGENT, APP_USER_AGENT)
            }.build()
        }.getOrElse { throw PageException("Bad address", it) }
        return withContext(Dispatchers.IO) {
            client.newCall(request).execute().use { response ->
                when {
                    isChallenge(response) -> Answer.Challenge
                    !response.isSuccessful -> Answer.Refused
                    else -> {
                        into.outputStream().use { out -> requireNotNull(response.body).byteStream().copyTo(out) }
                        if (PageFiles.looksLikeImage(into)) Answer.Ok else Answer.Refused
                    }
                }
            }
        }
    }

    companion object {
        private const val USER_AGENT = "User-Agent"
        private const val DECLINED_MS = 5 * 60_000L
        private val CHECK_MARKS = listOf("challenge-platform", "just a moment", "cf-chl", "checking your browser", "ddos-guard")
        private val APP_USER_AGENT = "Comicly/${BuildConfig.VERSION_NAME} (Android)"

        private val defaultClient by lazy {
            OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
        }

        /** Whether an answer is a browser check (Cloudflare, DDoS-Guard), told apart as the core does. */
        fun isChallenge(response: Response): Boolean {
            if (response.header("cf-mitigated").orEmpty().contains("challenge", ignoreCase = true)) return true
            val server = response.header("Server").orEmpty().lowercase()
            if (response.code !in setOf(403, 429, 503) || ("cloudflare" !in server && "ddos-guard" !in server)) return false
            // Those hosts also just refuse; only a check has one of these on its page.
            val page = runCatching { response.peekBody(16 * 1024).string() }.getOrDefault("").lowercase()
            return CHECK_MARKS.any { it in page }
        }

        /** The headers with the session's cookies (name=value parts) and user agent. */
        fun withSession(headers: Map<String, String>, session: WebSessionData?): Map<String, String> {
            if (session == null) return headers
            val cookies = session.cookies.map { it.substringBefore(';').trim() }.filter { '=' in it }
            val kept = headers.filterKeys {
                !it.equals("Cookie", ignoreCase = true) && !(session.userAgent != null && it.equals(USER_AGENT, ignoreCase = true))
            }
            return buildMap {
                putAll(kept)
                if (cookies.isNotEmpty()) put("Cookie", cookies.joinToString("; "))
                session.userAgent?.let { put(USER_AGENT, it) }
            }
        }
    }
}
