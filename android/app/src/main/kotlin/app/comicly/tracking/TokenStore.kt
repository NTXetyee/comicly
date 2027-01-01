package app.comicly.tracking

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import app.comicly.core.Tracker
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.BadPaddingException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** The key is gone, and with it everything encrypted with it. */
class KeyLostException : GeneralSecurityException()

/** Whether what was encrypted can't be read any more, now or later. */
private val Exception.isLoss: Boolean
    get() = this is KeyLostException || this is KeyPermanentlyInvalidatedException ||
        this is BadPaddingException || this is IllegalArgumentException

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
        val key = key() ?: throw KeyLostException()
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

    /** The token, or null. One that can never be decrypted (key lost, restored phone) is deleted. */
    fun load(tracker: Tracker): String? = load(keyFor(tracker))

    @Synchronized
    fun load(key: String): String? {
        val stored = prefs.getString(key, null) ?: return null
        return try {
            String(cipher.decrypt(Base64.decode(stored, Base64.NO_WRAP)), Charsets.UTF_8)
        } catch (e: Exception) {
            // The Keystore can also be out of reach for a moment: then the token stays for the next start.
            if (e.isLoss) delete(key)
            null
        }
    }

    /**
     * Written before it returns: a refreshed token retires the old one. False when the Keystore
     * can't be used; the sign-in then lasts until the app closes.
     */
    fun save(tracker: Tracker, token: String): Boolean = save(keyFor(tracker), token)

    @Synchronized
    fun save(key: String, token: String): Boolean = try {
        val plain = token.toByteArray(Charsets.UTF_8)
        // Once more before giving up: the old token is no good after this either way.
        val bytes = runCatching { cipher.encrypt(plain) }.getOrElse { cipher.encrypt(plain) }
        val sealed = Base64.encodeToString(bytes, Base64.NO_WRAP)
        prefs.edit(commit = true) { putString(key, sealed) }
        true
    } catch (e: Exception) {
        delete(key)
        false
    }

    fun delete(tracker: Tracker) = delete(keyFor(tracker))

    @Synchronized
    fun delete(key: String) = prefs.edit(commit = true) { remove(key) }

    companion object {
        const val FILE = "tracker_tokens"

        /** The sign-in for sync between devices. */
        const val GOOGLE_DRIVE = "googledrive"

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
