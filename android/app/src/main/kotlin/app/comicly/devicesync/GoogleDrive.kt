package app.comicly.devicesync

import app.comicly.core.googleDriveAvailable
import app.comicly.data.CoreGateway
import app.comicly.tracking.TokenStore

/** The account syncing goes through. [signInAgain]: Google doesn't take the sign-in any more. */
data class GoogleAccount(val name: String, val signInAgain: Boolean = false)

/** Sync through Google Drive without its app. The core does it all; this keeps the sign-in. A stand-in in tests. */
interface GoogleDrive {
    /** False in a build without Comicly's Google client: then nothing about it is shown. */
    val available: Boolean
    suspend fun account(): GoogleAccount?

    /** The page for the browser, which comes back to [redirect]. */
    suspend fun signInUrl(redirect: String): String

    /** Signs in with the address the browser came back with, and turns syncing on. */
    suspend fun finish(answer: String, deviceName: String)

    /** Hands the stored sign-in to the core, once after the start. */
    suspend fun restore()
    suspend fun forget()
}

class CoreGoogleDrive(private val core: CoreGateway, private val tokens: TokenStore) : GoogleDrive {
    override val available by lazy { googleDriveAvailable() }

    override suspend fun account() = core.call { deviceSyncState() }.let { s -> s.googleAccount?.let { GoogleAccount(it, s.needsSignIn) } }

    override suspend fun signInUrl(redirect: String) = core.call { googleDriveSignInUrl(redirect) }

    override suspend fun finish(answer: String, deviceName: String) {
        core.call { tokens.save(TokenStore.GOOGLE_DRIVE, googleDriveFinishSignIn(answer, deviceName)) }
    }

    override suspend fun restore() = core.call { googleDriveUseToken(tokens.load(TokenStore.GOOGLE_DRIVE)) }

    override suspend fun forget() = core.call { tokens.delete(TokenStore.GOOGLE_DRIVE) }
}
