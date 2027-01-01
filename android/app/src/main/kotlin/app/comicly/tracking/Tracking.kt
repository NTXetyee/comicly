package app.comicly.tracking

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Bundle
import app.comicly.core.CoreEvent
import app.comicly.core.Tracker
import app.comicly.data.CoreGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** The app-wide tracker services. */
class Tracking(
    val core: CoreGateway,
    val tokens: TokenStore,
    prefs: android.content.SharedPreferences,
    val calls: TrackerCalls = TrackerCalls(core),
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    constructor(context: Context, core: CoreGateway) : this(
        core,
        TokenStore(context),
        // Holds no secrets, only which sign-in is waiting; excluded from backups with the tokens.
        context.getSharedPreferences(TokenStore.FILE, Context.MODE_PRIVATE),
    )

    val sync = TrackerSync(calls, scope)
    val signIns = TrackerSignIns(calls, tokens, sync, TrackerRedirects(prefs), scope)

    init {
        core.addListener(::onEvent)
    }

    /** Called on the core's thread, so a refreshed token is stored before anything else happens. */
    fun onEvent(event: CoreEvent) {
        when (event) {
            is CoreEvent.TrackerTokenChanged -> tokens.save(event.tracker, event.token)
            is CoreEvent.TrackerMatching -> sync.onMatching(event)
            else -> Unit
        }
    }

    /** Hands the stored tokens to the core; syncs wait for this. */
    fun restoreTokens() {
        sync.ready = scope.launch {
            runCatching {
                core.call { TRACKERS.forEach { t -> tokens.load(t)?.let { trackerUseToken(t, it) } } }
            }
        }
    }

    suspend fun signOut(tracker: Tracker) {
        val preferred = calls.preferred()
        calls.signOut(tracker)
        tokens.delete(tracker)
        if (preferred == tracker) sync.reset()
    }

    /** A link Comicly was opened with; anything but a sign-in redirect is left alone. */
    fun handle(intent: Intent?) {
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return
        if (data.scheme == "comicly" && data.host == "auth") signIns.redirect(data.toString())
    }

    /** Syncs when the app starts and each time it comes back to the front. */
    fun watch(application: Application) {
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                private var started = 0
                private var recreating = false

                override fun onActivityStarted(activity: Activity) {
                    // A rotation stops and starts the screen without the app having left.
                    if (started++ == 0 && !recreating) sync.start(force = false)
                    recreating = false
                }

                override fun onActivityStopped(activity: Activity) {
                    started--
                    recreating = activity.isChangingConfigurations
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }
}
