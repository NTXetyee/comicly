package app.comicly.devicesync

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import app.comicly.BuildConfig
import app.comicly.core.CoreException
import app.comicly.data.CoreGateway
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/** The account syncing goes through. [signInAgain]: Google doesn't take the sign-in any more. */
data class GoogleAccount(val name: String, val signInAgain: Boolean = false)

/** Shows one of Google's windows and gives back what it answered; null when the user left it. */
typealias AskGoogle = suspend (PendingIntent) -> Intent?

/** Sync through Google Drive without its app. The core does it all; this gets the access. A stand-in in tests. */
interface GoogleDrive {
    /** False without Google Play services, and in test builds: Google only knows Comicly by its own key. */
    val available: Boolean
    suspend fun account(): GoogleAccount?

    /** Lets the user pick an account and turns syncing on. False when they changed their mind. */
    suspend fun signIn(deviceName: String, ask: AskGoogle): Boolean

    /** Before every round: fresh access for the core, without any window. [refused]: Google didn't take the last one. */
    suspend fun refresh(refused: Boolean = false)
}

/**
 * Google's own sign-in on the device, as Google asks of Android apps. Comicly never sees a password and keeps
 * nothing: Play services remembers the consent and gives access for an hour at a time.
 */
class PlayGoogleDrive(private val context: Context, private val core: CoreGateway) : GoogleDrive {
    private val client by lazy { Identity.getAuthorizationClient(context) }
    private var last: String? = null

    override val available: Boolean
        get() = BuildConfig.BUILD_TYPE == "release" &&
            GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS

    override suspend fun account() = core.call { deviceSyncState() }.let { s -> s.googleAccount?.let { GoogleAccount(it, s.needsSignIn) } }

    override suspend fun signIn(deviceName: String, ask: AskGoogle): Boolean {
        val request = request().setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT).build()
        val first = client.authorize(request).await()
        val window = first.pendingIntent
        val result = if (!first.hasResolution() || window == null) {
            first
        } else {
            val answer = ask(window) ?: return false
            try {
                client.getAuthorizationResultFromIntent(answer)
            } catch (e: ApiException) {
                if (e.statusCode == CommonStatusCodes.CANCELED) return false
                throw e
            }
        }
        // Google lets people untick what an app asks for.
        val token = result.token() ?: throw CoreException.Backup("Google Drive wasn't connected: Comicly wasn't allowed to use it")
        core.call { googleDriveConnect(token, deviceName) }
        last = token
        return true
    }

    override suspend fun refresh(refused: Boolean) {
        val name = account()?.name ?: return
        // Play services keeps handing out the same one until it is told.
        if (refused) last?.let { token -> runCatching { client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await() } }
        val request = request()
        if ('@' in name) request.setAccount(Account(name, "com.google"))
        val token = try {
            client.authorize(request.build()).await().token()
        } catch (e: ApiException) {
            Log.i("GoogleDrive", "No access: ${e.statusCode}")
            if (e.statusCode in PASSING) throw IOException(e)
            null
        }
        last = token
        core.call { googleDriveUseAccessToken(token) }
    }

    private fun request() = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(SCOPE)))

    private fun AuthorizationResult.token() = accessToken?.takeIf { !hasResolution() && SCOPE in grantedScopes }

    private companion object {
        /** A hidden folder of Comicly's own; nothing else in the Drive. */
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"

        /** No connection or a busy Google: the sign-in itself is fine. */
        val PASSING = setOf(
            CommonStatusCodes.NETWORK_ERROR, CommonStatusCodes.TIMEOUT, CommonStatusCodes.INTERRUPTED, CommonStatusCodes.INTERNAL_ERROR,
            CommonStatusCodes.API_NOT_CONNECTED, CommonStatusCodes.CONNECTION_SUSPENDED_DURING_CALL, CommonStatusCodes.RECONNECTION_TIMED_OUT,
            CommonStatusCodes.RECONNECTION_TIMED_OUT_DURING_UPDATE, CommonStatusCodes.REMOTE_EXCEPTION,
        )
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnCompleteListener { done ->
        val e = done.exception
        when {
            e != null -> c.resumeWithException(e)
            done.isCanceled -> c.cancel()
            else -> c.resume(done.result)
        }
    }
}
