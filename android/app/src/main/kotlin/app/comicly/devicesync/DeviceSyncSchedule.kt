package app.comicly.devicesync

import android.app.Activity
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.edit
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.comicly.ComiclyApplication
import app.comicly.core.CoreEvent
import app.comicly.data.CoreGateway
import app.comicly.tracking.TokenStore
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private class StoredSync(context: Context) : DeviceSyncStore {
    private val prefs = context.applicationContext.getSharedPreferences("device-sync", Context.MODE_PRIVATE)
    private fun put(key: String, value: String?) = prefs.edit { putString(key, value) }
    override var uri: String?
        get() = prefs.getString("folder", null)
        set(value) = put("folder", value)
    override var name: String?
        get() = prefs.getString("name", null)
        set(value) = put("name", value)
    override var google: Boolean
        get() = prefs.getBoolean("google", false)
        set(value) = prefs.edit { putBoolean("google", value) }
    override var own: String?
        get() = prefs.getString("own", null)
        set(value) = put("own", value)
    override var pushed: String?
        get() = prefs.getString("pushed", null)
        set(value) = put("pushed", value)
}

object DeviceSyncs {
    @Volatile
    private var instance: DeviceSync? = null

    fun of(context: Context, core: CoreGateway): DeviceSync = instance ?: synchronized(this) {
        val app = context.applicationContext
        instance ?: DeviceSync(core, File(app.filesDir, "device-sync"), StoredSync(app), { TreeFolder(app, Uri.parse(it)) }, deviceName(app), CoreGoogleDrive(core, TokenStore(app))).also { instance = it }
    }

    private fun deviceName(context: Context): String =
        Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)?.takeIf { it.isNotBlank() } ?: Build.MODEL
}

/**
 * When rounds run: when the app comes to the front, a while after something changed, now and then while it stays
 * open, and once more when it is left, so that the next device goes on where this one stopped.
 */
fun installDeviceSync(app: Application, core: CoreGateway) {
    val sync = DeviceSyncs.of(app, core)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    Schedule(app, core, sync, scope).start()
}

private class Schedule(private val app: Application, private val core: CoreGateway, private val sync: DeviceSync, private val scope: CoroutineScope) {
    private var waiting: Job? = null
    private var due = Long.MAX_VALUE
    private var visible = 0
    private var changed = false

    fun start() {
        scope.launch {
            core.events.collect {
                when (it) {
                    CoreEvent.LibraryChanged, CoreEvent.HistoryChanged, CoreEvent.FoldersChanged, CoreEvent.SourcesChanged -> {
                        changed = true
                        if (visible > 0) soon(if (sync.throughGoogle) AFTER_CHANGE_GOOGLE else AFTER_CHANGE)
                    }
                    else -> Unit
                }
            }
        }
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (visible++ > 0) return
                // Back from the folder picker or another app: a round just now would find nothing and hide what the last one brought.
                val ago = System.currentTimeMillis() / 1000 - (sync.state.value.lastAt ?: 0)
                if (changed || ago > JUST_NOW.inWholeSeconds) soon(3.seconds) else soon(often)
            }

            override fun onActivityStopped(activity: Activity) {
                visible = (visible - 1).coerceAtLeast(0)
                if (visible > 0 || activity.isChangingConfigurations) return
                waiting?.cancel()
                due = Long.MAX_VALUE
                // A job of the system's: Android may stop the app at any moment now.
                if (changed && sync.isOn) {
                    changed = false
                    WorkManager.getInstance(app).enqueueUniqueWork("device-sync", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<DeviceSyncWorker>().build())
                }
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }

    /** Not put off by the next change: reading page after page would never sync. */
    private fun soon(wait: Duration) {
        if (!sync.isOn && wait != 3.seconds) return
        val at = System.currentTimeMillis() + wait.inWholeMilliseconds
        if (at >= due) return
        due = at
        waiting?.cancel()
        waiting = scope.launch {
            delay(wait)
            due = Long.MAX_VALUE
            changed = false
            // Leaving the app must not cut a round short.
            scope.launch { sync.sync() }.join()
            if (visible > 0) soon(often)
        }
    }

    /** Google Drive doesn't say when another device wrote something, and asking it costs little. */
    private val often get() = if (sync.throughGoogle) 3.minutes else OFTEN

    private companion object {
        val AFTER_CHANGE_GOOGLE = 20.seconds

        /** Each time the whole file goes to the cloud app: less often than on a PC. */
        val AFTER_CHANGE = 1.minutes
        val OFTEN = 10.minutes
        val JUST_NOW = 1.minutes
    }
}

class DeviceSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val core = (applicationContext as? ComiclyApplication)?.core ?: return Result.success()
        DeviceSyncs.of(applicationContext, core).sync()
        return Result.success()
    }
}
