package app.comicly.data

import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the in-app browser (B6) read after the check: its cookies for the URL and its user agent. */
data class WebSessionData(val cookies: List<String>, val userAgent: String?)

/** What the in-app browser has in front of it (B6). */
enum class CheckPage {
    /** The check, or a page that turns visitors away: the user's turn. */
    CHECK,

    /** The site itself: the check is over. */
    PASSED,

    /**
     * An address made for the source's own requests, not for people (a POST opened as a page answers
     * "Method not allowed"). There is nothing to pass here: the site's front page
     * has the check, if there is one.
     */
    NOT_A_PAGE,
}

object CheckPages {
    // Titles of challenge interstitials that come with an ordinary status.
    private val Titles = listOf("just a moment", "attention required", "checking your browser", "ddos-guard", "please wait")

    /** [mitigated]: Cloudflare's own word for it, the answer had `cf-mitigated: challenge`. */
    fun judge(status: Int, title: String?, mitigated: Boolean): CheckPage = when {
        // Checks come with 403, 429 or 503; their titles are in the browser's language.
        mitigated || status in setOf(403, 429, 503) || Titles.any { title.orEmpty().contains(it, ignoreCase = true) } -> CheckPage.CHECK
        status >= 400 -> CheckPage.NOT_A_PAGE
        else -> CheckPage.PASSED
    }

    /** The site's front page; null when [url] is it already. */
    fun frontPage(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme == null || uri.rawAuthority == null) return null
        val path = uri.rawPath.orEmpty() + (uri.rawQuery?.let { "?$it" }.orEmpty())
        return if (path.isEmpty() || path == "/") null else "${uri.scheme}://${uri.rawAuthority}/"
    }
}

/**
 * One browser check at a time (B6). Calls that hit a check while another call's check for the same
 * host is open wait for it and reuse its answer, so several challenged calls show the browser once.
 * The core judges whether the session works: the caller retries its call once afterwards.
 */
class ChallengeGate(
    /** Shows the browser at a URL; null when the user closed it. */
    private val prompt: suspend (url: String) -> WebSessionData?,
    private val store: suspend (url: String, session: WebSessionData) -> Unit,
) {
    private class Answer(val seq: Long, val session: WebSessionData?)

    private val one = Mutex()
    private val answers = ConcurrentHashMap<String, Answer>()
    private val seq = AtomicLong()

    /** The session that passed, or null when the user closed the browser. */
    suspend fun pass(url: String): WebSessionData? {
        val host = hostOf(url)
        val asked = seq.get()
        return one.withLock {
            // Another call's check for this host finished while this one waited: same answer.
            answers[host]?.takeIf { it.seq > asked }?.let { return@withLock it.session }
            val session = prompt(url)
            if (session != null) store(url, session)
            answers[host] = Answer(seq.incrementAndGet(), session)
            session
        }
    }

    /** The session of the last check for the URL's host, if it passed. */
    fun known(url: String): WebSessionData? = answers[hostOf(url)]?.session

    companion object {
        /** The host without "www.", as the core keys its sessions. */
        fun hostOf(url: String): String =
            (runCatching { URI(url).host }.getOrNull() ?: url).lowercase().removePrefix("www.")
    }
}
