package app.comicly

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.comicly.core.Tracker
import app.comicly.tracking.KeystoreCipher
import app.comicly.tracking.TokenStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The Android Keystore exists only on a device; the unit tests use a cipher of their own. */
@RunWith(AndroidJUnit4::class)
class TokenStoreDeviceTest {
    private val prefs = InstrumentationRegistry.getInstrumentation().targetContext.getSharedPreferences("token_test", 0)

    @Test
    fun keepsATokenEncryptedAndForgetsItWithTheKey() {
        val token = "secret-".repeat(200)
        val store = TokenStore(prefs, KeystoreCipher("comicly.test"))
        assertTrue(store.save(Tracker.KITSU, token))
        assertFalse(prefs.all.values.any { "secret" in it.toString() })
        assertEquals(token, TokenStore(prefs, KeystoreCipher("comicly.test")).load(Tracker.KITSU))
        // Another key: a phone restored from a backup.
        assertNull(TokenStore(prefs, KeystoreCipher("comicly.test.other")).load(Tracker.KITSU))
        assertTrue(prefs.all.isEmpty())
    }
}
