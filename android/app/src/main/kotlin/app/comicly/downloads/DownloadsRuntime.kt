package app.comicly.downloads

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.util.Log
import androidx.core.content.ContextCompat
import app.comicly.core.CoreEvent
import app.comicly.data.CoreGateway
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/** Wires Android (network, lifecycle, notifications, WorkManager) to the core's download queue. */
object DownloadsRuntime {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.w("Comicly", "Downloads: ${e.javaClass.simpleName}") },
    )

    /** Null until the app has started (and in unit tests that don't start it). */
    @Volatile
    var host: DownloadHost? = null
        private set

    private var pauses: Pair<CoreGateway, DownloadPause>? = null

    /** One [DownloadPause] per core, shared by the screens, the notification and the worker. */
    @Synchronized
    fun pause(context: Context, core: CoreGateway): DownloadPause =
        pauses?.takeIf { it.first === core }?.second
            ?: DownloadPause(core, PrefsPauseStore(context.applicationContext)).also { pauses = core to it }

    fun start(app: Application, core: CoreGateway) {
        runCatching {
            val network = NetworkWatcher(app)
            val started = AtomicInteger()
            val host = DownloadHost(app, core, pause(app, core), network::isOnline, inFront = { started.get() > 0 })
            this.host = host
            DownloadNotifications.createChannel(app)

            // One consumer each, so events and network states are handled in order.
            val events = Channel<CoreEvent>(Channel.UNLIMITED)
            core.addListener { events.trySend(it) }
            scope.launch { for (event in events) runCatching { host.onEvent(event) } }
            val online = MutableStateFlow<Boolean?>(null)
            scope.launch { online.filterNotNull().collect { runCatching { host.networkChanged(it) } } }
            network.watch { online.value = it }

            app.registerActivityLifecycleCallbacks(
                object : Application.ActivityLifecycleCallbacks {
                    override fun onActivityStarted(activity: Activity) {
                        if (started.getAndIncrement() == 0) scope.launch { host.opened() }
                    }

                    override fun onActivityStopped(activity: Activity) {
                        started.decrementAndGet()
                    }

                    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                    override fun onActivityResumed(activity: Activity) = Unit
                    override fun onActivityPaused(activity: Activity) = Unit
                    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                    override fun onActivityDestroyed(activity: Activity) = Unit
                },
            )

            // The notification's actions. Registered here, it lives as long as the notification can.
            ContextCompat.registerReceiver(
                app,
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) {
                        scope.launch {
                            when (intent.action) {
                                DownloadNotifications.ACTION_PAUSE -> host.pause.userPause()
                                DownloadNotifications.ACTION_CANCEL_ALL -> host.cancelAll()
                            }
                        }
                    }
                },
                IntentFilter().apply {
                    addAction(DownloadNotifications.ACTION_PAUSE)
                    addAction(DownloadNotifications.ACTION_CANCEL_ALL)
                },
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )

            // A queue left from last time: the core is already working on it.
            scope.launch {
                runCatching { hideFromGallery(File(core.call { downloadDir() })) }
                runCatching { host.sync() }
            }
        }.onFailure { Log.w("Comicly", "Downloads run without background support: ${it.javaClass.simpleName}") }
    }
}
