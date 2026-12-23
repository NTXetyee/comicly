package app.comicly.tracking

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import app.comicly.core.Tracker
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts the stored tokens. Both calls throw when the key can't be used. */
interface TokenCipher {
    fun encrypt(plain: ByteArray): ByteArray

    fun decrypt(sealed: ByteArray): ByteArray
}

/** AES-GCM with a key that never leaves the Android Keystore. The result is the IV, then the ciphertext. */
class KeystoreCipher(private val alias: String = "comicly.trackers") : TokenCipher {
    override fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        return cipher.iv + cipher.doFinal(plain)
    }

    override fun decrypt(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        val key = checkNotNull(key()) { "no key" }
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private fun key(): SecretKey? = KeyStore.getInstance(PROVIDER).apply { load(null) }.getKey(alias, null) as? SecretKey

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        generateKey()
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/**
 * One token string per tracker, encrypted, in a preferences file of its own that backups and device
 * transfers leave out (res/xml/data_extraction_rules.xml).
 */
class TokenStore(private val prefs: SharedPreferences, private val cipher: TokenCipher) {
    constructor(context: Context, cipher: TokenCipher = KeystoreCipher()) :
        this(context.getSharedPreferences(FILE, Context.MODE_PRIVATE), cipher)

    /** The token, or null. One that can't be decrypted (key lost, restored phone) is deleted. */
    @Synchronized
    fun load(tracker: Tracker): String? {
        val stored = prefs.getString(keyFor(tracker), null) ?: return null
        return try {
            String(cipher.decrypt(Base64.decode(stored, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            delete(tracker)
            null
        }
    }

    /**
     * Written before it returns: a refreshed token retires the old one. False when the Keystore
     * can't be used; the sign-in then lasts until the app closes.
     */
    @Synchronized
    fun save(tracker: Tracker, token: String): Boolean = try {
        val sealed = Base64.encodeToString(cipher.encrypt(token.toByteArray(Charsets.UTF_8)), Base64.NO_WRAP)
        prefs.edit(commit = true) { putString(keyFor(tracker), sealed) }
        true
    } catch (e: Exception) {
        delete(tracker)
        false
    }

    @Synchronized
    fun delete(tracker: Tracker) = prefs.edit(commit = true) { remove(keyFor(tracker)) }

    companion object {
        const val FILE = "tracker_tokens"

        /** The names the Windows app uses. */
        fun keyFor(tracker: Tracker): String = when (tracker) {
            Tracker.ANI_LIST -> "anilist"
            Tracker.MY_ANIME_LIST -> "myanimelist"
            Tracker.KITSU -> "kitsu"
            Tracker.MANGA_UPDATES -> "mangaupdates"
            Tracker.MANGA_BAKA -> "mangabaka"
            else -> tracker.name.lowercase()
        }
    }
}
