package app.comicly.downloads

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.comicly.core.CoreEvent
import app.comicly.core.DownloadState
import app.comicly.ui.LocalCoreGateway

/**
 * Asks for the notification permission (Android 13+) once, when a download is first queued while
 * the app is open. A refusal changes nothing else.
 */
@Composable
fun DownloadNotificationPermission() {
    if (Build.VERSION.SDK_INT < 33) return
    val core = LocalCoreGateway.current
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(core, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Events only: a queue that is already there at launch doesn't ask.
            core.events.collect { event ->
                val prefs = downloadPrefs(context)
                if (event != CoreEvent.DownloadsChanged || prefs.getBoolean(ASKED, false)) return@collect
                val queued = runCatching { core.call { downloads() } }.getOrNull().orEmpty()
                    .any { it.state != DownloadState.FAILED }
                if (!queued) return@collect
                val permission = Manifest.permission.POST_NOTIFICATIONS
                if (ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED) return@collect
                prefs.edit { putBoolean(ASKED, true) }
                launcher.launch(permission)
            }
        }
    }
}

private const val ASKED = "asked_notifications"
