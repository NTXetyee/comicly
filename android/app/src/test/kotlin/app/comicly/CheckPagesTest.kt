package app.comicly

import app.comicly.core.CoreException
import app.comicly.data.CheckPage
import app.comicly.data.CheckPages
import app.comicly.data.WebSessionData
import app.comicly.data.refusedAfterCheck
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B6: telling a check from the site and from an address that isn't a page, as on Windows (W12). */
class CheckPagesTest : CoreTest() {
    private val gateway = testCore()

    @Test
    fun `the browser knows a check from the site and from a data address`() {
        val cases = listOf(
            Triple(200, "Read manga online", false) to CheckPage.PASSED,
            Triple(200, "Just a moment...", false) to CheckPage.CHECK,
            // Cloudflare speaks the browser's language.
            Triple(403, "Bir dakika lütfen...", true) to CheckPage.CHECK,
            Triple(403, "Bir dakika lütfen...", false) to CheckPage.CHECK,
            Triple(503, "", false) to CheckPage.CHECK,
            Triple(200, "", true) to CheckPage.CHECK,
            Triple(405, "example.org/api/rpc/browse", false) to CheckPage.NOT_A_PAGE,
            Triple(400, "example.org/wp-admin/admin-ajax.php", false) to CheckPage.NOT_A_PAGE,
        )
        for ((page, expected) in cases) assertEquals("$page", expected, CheckPages.judge(page.first, page.second, page.third))
    }

    @Test
    fun `a data address leads to the front page`() {
        assertEquals("https://www.example.org/", CheckPages.frontPage("https://www.example.org/wp-admin/admin-ajax.php?x=1"))
        assertNull(CheckPages.frontPage("https://www.example.org/"))
        assertNull(CheckPages.frontPage("https://www.example.org"))
        assertNull(CheckPages.frontPage("nonsense"))
    }

    @Test
    fun `a site that asks again after the check is said to refuse`() = runTest {
        val url = "https://www.example.org/a"
        gateway.browserCheck = { WebSessionData(listOf("pass=1"), "Browser/1") }
        suspend fun failure() = try {
            gateway.sourceCall<Unit> { throw CoreException.Challenge(url) }
            throw AssertionError("it was refused")
        } catch (e: CoreException.Challenge) {
            e
        }
        val refused = failure()
        assertTrue(refused.refusedAfterCheck)
        assertEquals(UiText.res(R.string.error_challenge_refused, "example.org"), refused.uiText())

        gateway.browserCheck = { null }
        val closed = failure()
        assertFalse(closed.refusedAfterCheck)
        assertEquals(UiText.res(R.string.error_challenge_host, "example.org"), closed.uiText())
    }
}
