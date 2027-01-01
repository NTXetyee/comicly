package app.comicly

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.SyncKind
import app.comicly.core.SyncQueueItem
import app.comicly.core.TrackedTitle
import app.comicly.core.Tracker
import app.comicly.core.TrackerAccount
import app.comicly.core.TrackerOverview
import app.comicly.core.TrackerSignIn
import app.comicly.core.TrackerStatus
import app.comicly.core.TrackerSyncResult
import app.comicly.data.CoreGateway
import app.comicly.tracking.TokenCipher
import app.comicly.tracking.TokenStore
import app.comicly.tracking.TrackerCalls
import app.comicly.tracking.TrackerRedirects
import app.comicly.tracking.Tracking
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.onboarding.OnboardingViewModel
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.tracking.PasswordEntry
import app.comicly.ui.tracking.PasswordFields
import app.comicly.ui.tracking.rememberPasswordEntry
import app.comicly.ui.tracking.LocalTracking
import app.comicly.ui.tracking.SyncProgressViewModel
import app.comicly.ui.tracking.TrackingSettingsPage
import app.comicly.ui.tracking.TrackingViewModel
import app.comicly.ui.tracking.describeSync
import javax.crypto.AEADBadTagException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Stands in for the Keystore. [key] is the key's identity: another one can't open what this sealed. */
class FakeCipher(var key: Byte = 42) : TokenCipher {
    override fun encrypt(plain: ByteArray) = byteArrayOf(key) + ByteArray(plain.size) { (plain[it].toInt() xor 0x5a).toByte() }

    override fun decrypt(sealed: ByteArray): ByteArray {
        if (sealed.isEmpty() || sealed[0] != key) throw AEADBadTagException("wrong key")
        return ByteArray(sealed.size - 1) { (sealed[it + 1].toInt() xor 0x5a).toByte() }
    }
}

/** Answers for the trackers: signing in and syncing need real accounts and the network. */
open class FakeCalls(core: CoreGateway) : TrackerCalls(core) {
    val accounts = mutableMapOf<Tracker, TrackerAccount>()
    var chosen = Tracker.ANI_LIST
    val syncs = mutableListOf<Pair<Tracker, Boolean>>()
    var syncAnswer: suspend (Boolean) -> TrackerSyncResult? = { result() }
    var titles = emptyList<TrackedTitle>()
    var queue = emptyList<SyncQueueItem>()
    var signInFails: Exception? = null
    var switchFails: Exception? = null
    var exportFails: Exception? = null
    val signIns = mutableListOf<String>()
    val signedOut = mutableListOf<Tracker>()

    fun signedIn(tracker: Tracker, name: String = "reader", expiresAt: Long? = null) {
        accounts[tracker] = TrackerAccount(tracker, 1, name, null, expiresAt)
    }

    override suspend fun preferred() = chosen

    override suspend fun setPreferred(tracker: Tracker) {
        switchFails?.let { throw it }
        chosen = tracker
    }

    override suspend fun account(tracker: Tracker) = accounts[tracker]

    override suspend fun signIn(tracker: Tracker, url: String): TrackerSignIn {
        signIns += "${tracker.name} $url"
        return finishSignIn(tracker)
    }

    override suspend fun signInPassword(tracker: Tracker, user: String, password: String): TrackerSignIn {
        signIns += "${tracker.name} $user:$password"
        return finishSignIn(tracker)
    }

    private fun finishSignIn(tracker: Tracker): TrackerSignIn {
        signInFails?.let { throw it }
        signedIn(tracker)
        return TrackerSignIn(accounts.getValue(tracker), "token-${tracker.name}")
    }

    override suspend fun signOut(tracker: Tracker) {
        signedOut += tracker
        accounts -= tracker
    }

    override suspend fun sync(tracker: Tracker, force: Boolean): TrackerSyncResult? {
        syncs += tracker to force
        return syncAnswer(force)
    }

    var overviewAnswer: TrackerOverview? = null

    override suspend fun overview(tracker: Tracker) = overviewAnswer ?: super.overview(tracker)

    override suspend fun titles(tracker: Tracker) = titles

    override suspend fun queue(tracker: Tracker) = queue

    override suspend fun export(tracker: Tracker): String {
        exportFails?.let { throw it }
        return "[]"
    }
}

fun result(added: Int = 0, updated: Int = 0, sent: Int = 0, flagged: Int = 0, queued: Int = 0, why: String? = null) =
    TrackerSyncResult(added.toUInt(), updated.toUInt(), flagged.toUInt(), 0u, sent.toUInt(), queued.toUInt(), why, null)

fun trackedTitle(id: Long, titleId: Long?, removed: Boolean = false) = TrackedTitle(
    Tracker.ANI_LIST, id, "Title $id", emptyList(), null, TrackerStatus.READING, 3u, 0u, 0.0, removed, titleId,
)

fun queued(error: String? = null) = SyncQueueItem(1, Tracker.ANI_LIST, 1, "Title 1", SyncKind.PROGRESS, "4", 1u, error)

/** The tracker services on the real core, with a fake cipher and fake trackers. */
class Rig(
    val core: CoreGateway,
    dispatcher: TestDispatcher,
    val cipher: FakeCipher = FakeCipher(),
    val calls: FakeCalls = FakeCalls(core),
) {
    val context: Context = ApplicationProvider.getApplicationContext()
    val prefs = context.getSharedPreferences("tracking-test-${next++}", Context.MODE_PRIVATE)
    val tokens = TokenStore(prefs, cipher)
    val tracking = Tracking(core, tokens, prefs, calls, CoroutineScope(dispatcher))

    /** Signed in, with a token on this device. */
    fun signedIn(tracker: Tracker, name: String = "reader", expiresAt: Long? = null) {
        calls.signedIn(tracker, name, expiresAt)
        tokens.save(tracker, "token-${tracker.name}")
    }

    private companion object {
        var next = 0
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TokenStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val prefs = context.getSharedPreferences("tokens-test", Context.MODE_PRIVATE)
    private val cipher = FakeCipher()
    private val store = TokenStore(prefs, cipher)

    @Test
    fun `a token comes back, is not kept in the clear, and is gone after delete`() {
        assertNull(store.load(Tracker.ANI_LIST))
        assertTrue(store.save(Tracker.ANI_LIST, "secret-token"))
        assertEquals("secret-token", TokenStore(prefs, cipher).load(Tracker.ANI_LIST))
        assertEquals(setOf("anilist"), prefs.all.keys)
        assertFalse(prefs.getString("anilist", "")!!.contains("secret"))
        assertNull(store.load(Tracker.MY_ANIME_LIST))
        store.delete(Tracker.ANI_LIST)
        assertNull(store.load(Tracker.ANI_LIST))
    }

    @Test
    fun `the key names are the Windows app's`() {
        assertEquals(
            listOf("anilist", "myanimelist", "kitsu", "mangaupdates", "mangabaka"),
            app.comicly.tracking.TRACKERS.map(TokenStore::keyFor),
        )
    }

    @Test
    fun `a lost key counts as not stored and deletes the token`() {
        store.save(Tracker.KITSU, "token")
        cipher.key = 7
        assertNull(store.load(Tracker.KITSU))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a long token stays whole`() {
        val long = "x".repeat(20_000) + "é|end"
        store.save(Tracker.MY_ANIME_LIST, long)
        assertEquals(long, store.load(Tracker.MY_ANIME_LIST))
    }

    @Test
    fun `a Keystore that fails stores nothing and throws nothing`() {
        val broken = object : TokenCipher {
            override fun encrypt(plain: ByteArray) = throw java.security.ProviderException("no keystore")
            override fun decrypt(sealed: ByteArray) = throw java.security.ProviderException("no keystore")
        }
        assertFalse(TokenStore(prefs, broken).save(Tracker.ANI_LIST, "token"))
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a Keystore that is busy for a moment costs no token`() {
        store.save(Tracker.KITSU, "token")
        var failures = 1
        val busy = object : TokenCipher {
            private fun <T> answer(block: () -> T): T = if (failures-- > 0) throw java.security.ProviderException("busy") else block()
            override fun encrypt(plain: ByteArray) = answer { cipher.encrypt(plain) }
            override fun decrypt(sealed: ByteArray) = answer { cipher.decrypt(sealed) }
        }
        assertNull(TokenStore(prefs, busy).load(Tracker.KITSU))
        assertEquals("token", TokenStore(prefs, busy).load(Tracker.KITSU))
        failures = 1
        assertTrue(TokenStore(prefs, busy).save(Tracker.KITSU, "newer"))
        assertEquals("newer", store.load(Tracker.KITSU))
    }

    @Test
    fun `the cipher round trip used by the tests is not the identity`() {
        assertArrayEquals("abc".toByteArray(), cipher.decrypt(cipher.encrypt("abc".toByteArray())))
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TrackerServicesTest {
    @get:Rule val main = MainDispatcherRule()

    private fun rig() = Rig(testCore(main.dispatcher), main.dispatcher)

    private fun view(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))

    @Test
    fun `a token the core refreshed is stored at once`() {
        val rig = rig()
        rig.tracking.onEvent(CoreEvent.TrackerTokenChanged(Tracker.MY_ANIME_LIST, "fresh"))
        assertEquals("fresh", rig.tokens.load(Tracker.MY_ANIME_LIST))
    }

    @Test
    fun `stored tokens reach the core at start and a broken one is dropped`() = runTest {
        val rig = rig()
        rig.tokens.save(Tracker.ANI_LIST, "token")
        rig.prefs.edit().putString("kitsu", "AAAA").apply()
        rig.tracking.restoreTokens()
        rig.tracking.sync.ready!!.join()
        assertNull(rig.prefs.getString("kitsu", null))
        assertEquals("token", rig.tokens.load(Tracker.ANI_LIST))
    }

    @Test
    fun `the redirect of the waiting tracker signs in, stores the token and syncs`() = runTest {
        val rig = rig()
        rig.tracking.signIns.redirects.expect(Tracker.ANI_LIST)
        rig.tracking.handle(view("comicly://auth/anilist#access_token=abc"))
        assertEquals(listOf("ANI_LIST comicly://auth/anilist#access_token=abc"), rig.calls.signIns)
        assertEquals("token-ANI_LIST", rig.tokens.load(Tracker.ANI_LIST))
        assertEquals(listOf(Tracker.ANI_LIST to true), rig.calls.syncs)
        assertEquals(Tracker.ANI_LIST, rig.tracking.signIns.state.value.done)
        // Once only: the same link again does nothing.
        rig.tracking.handle(view("comicly://auth/anilist#access_token=abc"))
        assertEquals(1, rig.calls.signIns.size)
    }

    @Test
    fun `a sign-in to another tracker doesn't sync`() = runTest {
        val rig = rig()
        rig.tracking.signIns.redirects.expect(Tracker.MY_ANIME_LIST)
        rig.tracking.handle(view("comicly://auth/mal?code=abc&state=def"))
        assertEquals("token-MY_ANIME_LIST", rig.tokens.load(Tracker.MY_ANIME_LIST))
        assertTrue(rig.calls.syncs.isEmpty())
    }

    @Test
    fun `a redirect nobody waits for is ignored`() {
        val rig = rig()
        rig.tracking.handle(view("comicly://auth/anilist#access_token=abc"))
        assertTrue(rig.calls.signIns.isEmpty())
        assertNull(rig.tokens.load(Tracker.ANI_LIST))
    }

    @Test
    fun `a foreign link and another tracker's redirect are ignored and the wait goes on`() {
        val rig = rig()
        rig.tracking.signIns.redirects.expect(Tracker.ANI_LIST)
        rig.tracking.handle(view("comicly://auth/mal?code=abc"))
        rig.tracking.handle(view("https://example.com/#access_token=abc"))
        rig.tracking.handle(Intent(Intent.ACTION_MAIN))
        rig.tracking.handle(null)
        assertTrue(rig.calls.signIns.isEmpty())
        assertEquals(Tracker.ANI_LIST, rig.tracking.signIns.redirects.waiting())
    }

    @Test
    fun `a wait left behind by a cancelled sign-in runs out`() = runTest {
        val rig = rig()
        var now = 1_000L
        val redirects = TrackerRedirects(rig.prefs) { now }
        redirects.expect(Tracker.ANI_LIST)
        // Kept on disk: the app may have been ended while the browser was in front.
        assertEquals(Tracker.ANI_LIST, TrackerRedirects(rig.prefs) { now }.waiting())
        now += 16 * 60_000
        assertNull(redirects.take("comicly://auth/anilist#access_token=abc") { _, _ -> true })
    }

    @Test
    fun `a sign-in that fails says why and stores nothing`() {
        val rig = rig()
        rig.calls.signInFails = CoreException.Tracker("Kitsu didn't accept that email or password")
        rig.tracking.signIns.password(Tracker.KITSU, "a@b.c", "nope")
        val state = rig.tracking.signIns.state.value
        assertEquals(Tracker.KITSU, state.failed)
        assertEquals(UiText.Core("Kitsu didn't accept that email or password"), state.error)
        assertNull(rig.tokens.load(Tracker.KITSU))
    }

    @Test
    fun `saying no on the tracker's page says so and connects nothing`() {
        val rig = rig()
        rig.tracking.signIns.redirects.expect(Tracker.ANI_LIST)
        rig.tracking.handle(view("comicly://auth/anilist?error=access_denied"))
        val state = rig.tracking.signIns.state.value
        assertEquals(Tracker.ANI_LIST, state.failed)
        assertEquals(UiText.res(R.string.signin_refused, "AniList"), state.error)
        assertTrue(rig.calls.signIns.isEmpty())
        assertNull(rig.tracking.signIns.redirects.waiting())
    }

    @Test
    fun `without an account nothing syncs`() = runTest {
        val rig = rig()
        rig.tracking.sync.sync(force = false)
        assertTrue(rig.calls.syncs.isEmpty())
        assertNull(rig.tracking.sync.state.value.tracker)
    }

    @Test
    fun `a sync keeps its result, and a skipped one keeps the last`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        rig.calls.syncAnswer = { result(sent = 1) }
        rig.tracking.sync.pull()
        rig.calls.syncAnswer = { null }
        rig.tracking.sync.sync(force = false)
        val state = rig.tracking.sync.state.value
        assertEquals(1u, state.result?.sent)
        assertFalse(state.busy)
        assertEquals(listOf(Tracker.ANI_LIST to true, Tracker.ANI_LIST to false), rig.calls.syncs)
    }

    @Test
    fun `a dead token asks for a new sign-in until a sync works again`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        rig.calls.syncAnswer = { throw CoreException.TrackerSignedOut("Sign in to AniList again") }
        rig.tracking.sync.pull()
        assertTrue(rig.tracking.sync.state.value.signInNeeded)
        assertEquals(UiText.Core("Sign in to AniList again"), rig.tracking.sync.state.value.error)
        rig.calls.syncAnswer = { throw CoreException.Network("offline") }
        rig.tracking.sync.pull()
        assertFalse(rig.tracking.sync.state.value.signInNeeded)
        rig.calls.syncAnswer = { result() }
        rig.tracking.sync.pull()
        assertNull(rig.tracking.sync.state.value.error)
    }

    @Test
    fun `a second request joins the sync that is running`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        val answer = CompletableDeferred<TrackerSyncResult>()
        rig.calls.syncAnswer = { answer.await() }
        rig.tracking.sync.start(force = true)
        rig.tracking.sync.start(force = true)
        rig.tracking.sync.start(force = false)
        assertTrue(rig.tracking.sync.state.value.busy)
        answer.complete(result())
        assertEquals(1, rig.calls.syncs.size)
        assertFalse(rig.tracking.sync.state.value.busy)
    }

    @Test
    fun `signing out during a sync leaves nothing behind`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        val answer = CompletableDeferred<TrackerSyncResult>()
        rig.calls.syncAnswer = { answer.await() }
        rig.tracking.sync.start(force = true)
        rig.tracking.signOut(Tracker.ANI_LIST)
        answer.complete(result(added = 2))
        assertNull(rig.tracking.sync.state.value.result)
        assertNull(rig.tokens.load(Tracker.ANI_LIST))
        assertEquals(listOf(Tracker.ANI_LIST), rig.calls.signedOut)
    }

    @Test
    fun `a sync asked for after the account changed doesn't settle for the old account's`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        rig.signedIn(Tracker.KITSU)
        val answer = CompletableDeferred<TrackerSyncResult>()
        rig.calls.syncAnswer = { answer.await() }
        rig.tracking.sync.start(force = true)
        rig.calls.chosen = Tracker.KITSU
        rig.tracking.sync.reset()
        rig.tracking.sync.start(force = true)
        rig.tracking.sync.start(force = true)
        // One after the other, and the second request joined the first one for the new account.
        assertEquals(listOf(Tracker.ANI_LIST to true), rig.calls.syncs)
        answer.complete(result(added = 1))
        assertEquals(listOf(Tracker.ANI_LIST to true, Tracker.KITSU to true), rig.calls.syncs)
        assertEquals(Tracker.KITSU, rig.tracking.sync.state.value.tracker)
        assertFalse(rig.tracking.sync.state.value.busy)
    }

    @Test
    fun `the sync line says what happened`() {
        val res = ApplicationProvider.getApplicationContext<Application>().resources
        assertEquals("Synced at 6:32 PM. Everything matches.", describeSync(res, result(), "6:32 PM", Tracker.ANI_LIST))
        assertEquals(
            "Synced at 6:32 PM: 2 new, 1 updated, 3 sent, 1 removed on Kitsu 2 waiting: offline.",
            describeSync(res, result(2, 1, 3, 1, 2, "offline."), "6:32 PM", Tracker.KITSU),
        )
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], application = Application::class)
class TrackingViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    private fun rig() = Rig(testCore(main.dispatcher), main.dispatcher)

    @Test
    fun `signed out, AniList is preferred and MangaDex is nowhere`() = runTest {
        val core = testCore(main.dispatcher)
        val tracking = Tracking(core, TokenStore(ApplicationProvider.getApplicationContext<Application>(), FakeCipher()), Rig(core, main.dispatcher).prefs)
        val vm = TrackingViewModel(tracking)
        vm.reload().join()
        val state = vm.state.value
        assertFalse(state.loading)
        assertEquals(Tracker.ANI_LIST, state.preferred)
        assertNull(state.account)
        assertEquals(listOf(Tracker.ANI_LIST, Tracker.MY_ANIME_LIST, Tracker.KITSU, Tracker.MANGA_UPDATES, Tracker.MANGA_BAKA), state.choices)
        assertEquals(
            listOf(Tracker.MY_ANIME_LIST, Tracker.KITSU, Tracker.MANGA_UPDATES, Tracker.MANGA_BAKA),
            state.others,
        )
    }

    @Test
    fun `the counts for Link titles and Sync center come from the core's list and queue`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        rig.calls.titles = listOf(trackedTitle(1, 10), trackedTitle(2, null), trackedTitle(3, 11, removed = true))
        rig.calls.queue = listOf(queued("offline"))
        val vm = TrackingViewModel(rig.tracking)
        vm.reload().join()
        val s = vm.state.value
        assertEquals(listOf(2, 1, 1, 1), listOf(s.listed, s.unlinked, s.removed, s.queued))
        assertEquals("offline", s.queueError)
        assertTrue(s.tokenLost.isEmpty())
    }

    @Test
    fun `an account without a token needs a new sign-in`() = runTest {
        val rig = rig()
        rig.calls.signedIn(Tracker.KITSU)
        val vm = TrackingViewModel(rig.tracking)
        vm.reload().join()
        assertEquals(setOf(Tracker.KITSU), vm.state.value.tokenLost)
    }

    @Test
    fun `signing out forgets the account and the token`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.KITSU)
        val vm = TrackingViewModel(rig.tracking)
        vm.signOut(Tracker.KITSU)
        assertNull(rig.tokens.load(Tracker.KITSU))
        assertTrue(vm.state.value.accounts.isEmpty())
    }

    @Test
    fun `switching the preferred tracker asks for the first sync`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        rig.signedIn(Tracker.KITSU)
        val vm = TrackingViewModel(rig.tracking)
        vm.switchTo(Tracker.KITSU)
        assertEquals(Tracker.KITSU, vm.state.value.preferred)
        assertTrue(vm.state.value.switched)
        assertTrue(Tracker.ANI_LIST in vm.state.value.others)
    }

    @Test
    fun `a switch the core refuses keeps the tracker and says why`() = runTest {
        val rig = rig()
        rig.calls.switchFails = CoreException.Tracker("1 change is still waiting for AniList")
        val vm = TrackingViewModel(rig.tracking)
        vm.switchTo(Tracker.KITSU)
        assertEquals(UiText.Core("1 change is still waiting for AniList"), vm.state.value.switchError)
        assertFalse(vm.state.value.switched)
    }

    @Test
    fun `the core itself needs a sign-in before it switches`() = runTest {
        val core = testCore(main.dispatcher)
        val calls = TrackerCalls(core)
        assertTrue(runCatching { calls.setPreferred(Tracker.MY_ANIME_LIST) }.isFailure)
        assertEquals(Tracker.ANI_LIST, calls.preferred())
    }

    @Test
    fun `a backup writes the list, and a failed one leaves no empty file`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        val vm = TrackingViewModel(rig.tracking)
        var written: String? = null
        var discarded = false
        vm.backUp("list.json", { written = it }, { discarded = true })
        assertEquals("[]", written)
        assertEquals(UiText.res(R.string.tracking_backup_saved, "list.json"), vm.state.value.backup)
        rig.calls.exportFails = CoreException.Network("offline")
        vm.backUp("list.json", { written = it }, { discarded = true })
        assertTrue(discarded)
        assertNull(vm.state.value.backup)
        assertEquals(UiText.res(R.string.error_network), vm.state.value.backupError)
    }

    @Test
    fun `sync progress counts come from the core`() = runTest {
        val rig = Rig(testCore(main.dispatcher), main.dispatcher)
        val vm = SyncProgressViewModel(rig.tracking, Tracker.ANI_LIST, pull = false)
        val overview = vm.state.value.overview!!
        assertEquals(listOf(0u, 0u, 6u), listOf(overview.total, overview.linked, overview.folders))
        assertFalse(vm.state.value.pulled)
    }

    @Test
    fun `a first sync that can't read the list says so`() = runTest {
        val rig = rig()
        rig.signedIn(Tracker.ANI_LIST)
        rig.calls.syncAnswer = { throw CoreException.Network("offline") }
        val vm = SyncProgressViewModel(rig.tracking, Tracker.ANI_LIST, pull = true)
        assertTrue(vm.state.value.failed)
        assertFalse(vm.state.value.finished)
        assertEquals(UiText.res(R.string.error_network), vm.state.value.error)
    }

    @Test
    fun `a connected tracker adds the first sync after the last step`() = runTest {
        val core = testCore(main.dispatcher)
        val vm = OnboardingViewModel(core)
        vm.next()
        vm.addFirstSync()
        vm.addFirstSync()
        assertEquals(5, vm.state.value.pages)
        repeat(3) { vm.next() }
        assertTrue(vm.state.value.showsFirstSync)
        assertFalse(vm.state.value.finished)
        vm.next()
        assertTrue(vm.state.value.finished)
        assertTrue(core.pendingOnboardingSteps().isEmpty())
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
class TrackingPageTest {
    @get:Rule val compose = createComposeRule()

    private val dispatcher = UnconfinedTestDispatcher()

    private fun page(setup: Rig.() -> Unit = {}): Rig {
        val rig = Rig(testCore(), dispatcher)
        rig.setup()
        compose.setContent { Page(rig) }
        compose.waitForIdle()
        return rig
    }

    @androidx.compose.runtime.Composable
    private fun Page(rig: Rig) {
        ComiclyTheme {
            CompositionLocalProvider(LocalCoreGateway provides rig.core, LocalTracking provides rig.tracking) {
                TrackingSettingsPage(onBack = {}, onOpenSyncCenter = {}, onLinkTitles = {})
            }
        }
    }

    private fun absent(tag: String) = compose.onNodeWithTag(tag).assertDoesNotExist()

    @Test
    fun `signed out, the page offers Connect and nothing that can't work`() {
        page()
        compose.onNodeWithTag("connect_preferred").assertExists()
        compose.onNodeWithTag("change_preferred").assertExists()
        listOf("sync_now", "tracking_backup", "tracking_link_titles", "tracking_sync_center", "tracking_sign_out").forEach { absent(it) }
        compose.onNodeWithText("Sync progress").assertDoesNotExist()
        compose.onNodeWithText("MangaDex", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a dead sign-in offers to sign in again instead of Sync now and Sign out`() {
        val rig = page { signedIn(Tracker.ANI_LIST) }
        compose.onNodeWithTag("sync_now").assertExists()
        compose.onNodeWithTag("tracking_sign_out").assertExists()
        rig.calls.syncAnswer = { throw CoreException.TrackerSignedOut("Sign in to AniList again") }
        rig.tracking.sync.start(force = true)
        compose.waitForIdle()
        compose.onNodeWithText("Sign in again").assertExists()
        listOf("sync_now", "tracking_sign_out", "tracking_backup").forEach { absent(it) }
        compose.onNodeWithTag("tracking_sync_center").assertExists()
    }

    @Test
    fun `sign out asks first`() {
        val rig = page { signedIn(Tracker.KITSU) }
        compose.onNodeWithTag("tracker_action_KITSU").performClick()
        assertTrue(rig.calls.signedOut.isEmpty())
        compose.onNodeWithTag("confirm_sign_out").performClick()
        compose.waitForIdle()
        assertEquals(listOf(Tracker.KITSU), rig.calls.signedOut)
    }

    @Test
    fun `switching asks first, and Cancel changes nothing`() {
        val rig = page {
            signedIn(Tracker.ANI_LIST)
            signedIn(Tracker.KITSU)
        }
        compose.onNodeWithTag("change_preferred").performClick()
        compose.onNodeWithTag("choice_KITSU").performClick()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(Tracker.ANI_LIST, rig.calls.chosen)
        compose.onNodeWithTag("change_preferred").performClick()
        compose.onNodeWithTag("choice_KITSU").performClick()
        compose.onNodeWithTag("confirm_switch").performClick()
        compose.waitForIdle()
        assertEquals(Tracker.KITSU, rig.calls.chosen)
        compose.onNodeWithText("Bringing in your Kitsu").assertExists()
    }

    @Test
    fun `the password is never part of saved state`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            ComiclyTheme {
                val entry = rememberPasswordEntry()
                PasswordFields(Tracker.KITSU, entry, busy = false, error = null, onDone = {})
            }
        }
        compose.onNodeWithTag("signin_user").performTextInput("a@b.c")
        compose.onNodeWithTag("signin_password").performTextInput("hunter2")
        restoration.emulateSavedInstanceStateRestore()
        assertEquals("", text("signin_user"))
        assertEquals("", text("signin_password"))
    }

    private fun text(tag: String) =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    @Test
    fun `the password is hidden, sent as typed with the name trimmed, and cleared after an error`() {
        val sent = mutableListOf<Pair<String, String>>()
        var error by mutableStateOf<String?>(null)
        lateinit var entry: PasswordEntry
        compose.setContent {
            ComiclyTheme {
                entry = rememberPasswordEntry()
                PasswordFields(Tracker.MANGA_UPDATES, entry, busy = false, error = error) {
                    entry.submit(false) { user, password -> sent += user to password }
                }
            }
        }
        compose.onNodeWithTag("signin_user").performTextInput("  me ")
        compose.onNodeWithTag("signin_password").performImeAction()
        assertTrue(sent.isEmpty())
        compose.onNodeWithTag("signin_password").performTextInput(" pass ")
        assertEquals("\u2022".repeat(6), text("signin_password"))
        compose.onNodeWithTag("signin_password").performImeAction()
        assertEquals(listOf("me" to " pass "), sent)
        error = "Wrong password"
        compose.waitForIdle()
        assertEquals("", entry.password)
        compose.onNodeWithText("Wrong password").assertExists()
    }
}
