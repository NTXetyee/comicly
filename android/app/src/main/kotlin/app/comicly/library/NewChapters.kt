package app.comicly.library

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.comicly.MainActivity
import app.comicly.R
import app.comicly.core.LibraryRefreshResult
import app.comicly.data.CoreGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

private const val CHANNEL = "new_chapters"
private const val NOTIFICATION_ID = 4101
private const val OPEN_UPDATES = "app.comicly.OPEN_UPDATES"

/** A tapped "new chapters" notification waiting for the UI to show Updates. */
object UpdatesRequest {
    private val _pending = MutableStateFlow(false)
    val pending: StateFlow<Boolean> = _pending.asStateFlow()
    fun open() {
        _pending.value = true
    }
    fun done() {
        _pending.value = false
    }
}

/** Whether the user allows Comicly's notifications (the permission on Android 13+, and the app's switch). */
fun notificationsAllowed(context: Context): Boolean =
    (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
        NotificationManagerCompat.from(context).areNotificationsEnabled()

@SuppressLint("MissingPermission") // notificationsAllowed checks it.
internal fun postNewChapters(context: Context, result: LibraryRefreshResult) {
    if (!notificationsAllowed(context)) return
    context.getSystemService(NotificationManager::class.java).createNotificationChannel(
        NotificationChannel(CHANNEL, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_DEFAULT),
    )
    val open = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setAction(OPEN_UPDATES).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
    val text = notificationText(context.resources, result)
    NotificationManagerCompat.from(context).notify(
        NOTIFICATION_ID,
        NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_notifications)
            .setContentTitle(context.getString(R.string.notification_channel))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build(),
    )
}

/**
 * Connects the refresher to the app: the network rule, the notification and its tap, and
 * "Refresh when the app opens".
 */
fun installLibraryRefresh(app: Application, core: CoreGateway) {
    val refresher = LibraryRefresher.of(core)
    var started = 0
    var opened = false
    refresher.networkAllowed = { !app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }
    refresher.appInFront = { started > 0 }
    refresher.notify = { postNewChapters(app, it) }
    app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            if (activity !is MainActivity) return
            val handle = { intent: Intent? -> if (intent?.action == OPEN_UPDATES) UpdatesRequest.open() }
            // A recreated activity still holds the intent it was started with.
            if (savedInstanceState == null) handle(activity.intent)
            (activity as ComponentActivity).addOnNewIntentListener { handle(it) }
            if (opened) return
            opened = true
            CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
                if (runCatching { core.settings().refreshOnAppOpen }.getOrDefault(false)) refresher.refresh(automatic = true)
            }
        }

        override fun onActivityStarted(activity: Activity) {
            started++
        }

        override fun onActivityStopped(activity: Activity) {
            started--
        }

        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    })
}
