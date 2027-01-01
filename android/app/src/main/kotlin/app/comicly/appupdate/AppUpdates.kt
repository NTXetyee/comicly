package app.comicly.appupdate

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import app.comicly.BuildConfig
import app.comicly.R
import app.comicly.core.AppPlatform
import app.comicly.core.AppUpdate
import app.comicly.core.CoreEvent
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import java.io.File
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class UpdateStep { Idle, Looking, Downloading }

data class AppUpdateState(
    /** False for test builds: they carry another key, so no release can be installed over them. */
    val supported: Boolean = true,
    val step: UpdateStep = UpdateStep.Idle,
    /** The newer version, once one is known. */
    val update: AppUpdate? = null,
    /** Downloaded and checked: installing it needs no connection. */
    val file: File? = null,
    /** The user asked, and this is the newest version. */
    val upToDate: Boolean = false,
    val error: UiText? = null,
)

/** Where the core looks. A stand-in in tests. */
interface UpdateSource {
    suspend fun find(asked: Boolean): AppUpdate?
    suspend fun download(update: AppUpdate, folder: File): File
}

/**
 * New versions of Comicly from its releases on GitHub. The core finds them and only hands over the released
 * file; Android then asks the user and installs it. Nothing is installed without a tap.
 */
class AppUpdates(
    private val source: UpdateSource,
    private val folder: File,
    supported: Boolean,
    /** Mobile data: say that there is a new version, but leave the download to the user. */
    private val metered: () -> Boolean,
    /** Can Android install this file over the running app? */
    private val fits: (File) -> Boolean,
    private val backup: suspend () -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val one = Mutex()
    private val _state = MutableStateFlow(AppUpdateState(supported = supported))
    val state: StateFlow<AppUpdateState> = _state.asStateFlow()

    /** [asked]: the user tapped, so the answer is said, also "no" and "it didn't work". */
    suspend fun look(asked: Boolean) = one.withLock {
        if (!_state.value.supported) return@withLock
        _state.update { it.copy(step = if (asked) UpdateStep.Looking else it.step, error = null, upToDate = false) }
        val found = try {
            source.find(asked)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i("AppUpdates", "No answer", e)
            _state.update { it.copy(step = UpdateStep.Idle, error = if (asked) UiText.res(R.string.update_no_answer) else null) }
            return@withLock
        }
        if (found == null) {
            withContext(io) { folder.deleteRecursively() }
            _state.update { it.copy(step = UpdateStep.Idle, update = null, file = null, upToDate = asked) }
            return@withLock
        }
        _state.update { it.copy(step = UpdateStep.Idle, update = found, file = it.file.takeIf { _ -> it.update == found }) }
        if (_state.value.file == null && !metered()) fetch(found, asked = false)
    }

    /** The file to give to Android, after a backup. Null: [state] says why. */
    suspend fun prepare(): File? = one.withLock {
        val update = _state.value.update ?: return@withLock null
        // Looked at again: the system may have cleared it since.
        val file = _state.value.file?.takeIf { withContext(io) { it.isFile } } ?: fetch(update, asked = true) ?: return@withLock null
        backup()
        file
    }

    private suspend fun fetch(update: AppUpdate, asked: Boolean): File? {
        _state.update { it.copy(step = UpdateStep.Downloading, file = null, error = null) }
        return try {
            withContext(io) { folder.listFiles().orEmpty().filter { it.name != update.fileName }.forEach { it.delete() } }
            val file = source.download(update, folder)
            if (withContext(io) { !fits(file) }) {
                Log.w("AppUpdates", "${update.version} can't be installed over this app")
                withContext(io) { file.delete() }
                _state.update { it.copy(step = UpdateStep.Idle, update = null, error = if (asked) UiText.res(R.string.update_wont_fit) else null) }
                return null
            }
            _state.update { it.copy(step = UpdateStep.Idle, file = file) }
            file
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.i("AppUpdates", "No download", e)
            _state.update { it.copy(step = UpdateStep.Idle, error = if (asked) UiText.res(R.string.update_no_download) else null) }
            null
        }
    }

    companion object {
        @Volatile
        private var instance: AppUpdates? = null

        fun of(context: Context, core: CoreGateway): AppUpdates = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: AppUpdates(
                CoreSource(core, app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()),
                File(app.filesDir, "update"),
                supported = BuildConfig.BUILD_TYPE == "release",
                metered = { app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered },
                fits = { app.canUpdateTo(it) },
                backup = { runCatching { core.call { backupBeforeUpdate() } }.onFailure { Log.w("AppUpdates", "No backup", it) } },
            ).also { instance = it }
        }
    }
}

private class CoreSource(private val core: CoreGateway, private val running: String) : UpdateSource {
    private val file = Build.SUPPORTED_ABIS.first().let { if (it in ABIS) "comicly-$it.apk" else "comicly-universal.apk" }

    override suspend fun find(asked: Boolean) = core.call { checkAppUpdate(AppPlatform.ANDROID, running, file, asked) }
    override suspend fun download(update: AppUpdate, folder: File) = File(core.call { downloadAppUpdate(update, folder.path) })

    private companion object {
        /** The releases have a file for each of these. */
        val ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86_64")
    }
}

/** The same app with the same key, and not older: Android would refuse anything else, after asking the user. */
private fun Context.canUpdateTo(file: File): Boolean {
    val new = packageManager.getPackageArchiveInfo(file.path, SIGNERS) ?: return false
    val old = packageManager.getPackageInfo(packageName, SIGNERS)
    return new.packageName == packageName &&
        PackageInfoCompat.getLongVersionCode(new) > PackageInfoCompat.getLongVersionCode(old) &&
        old.keys().let { it.isNotEmpty() && it == new.keys() }
}

@Suppress("DEPRECATION")
private val SIGNERS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES

@Suppress("DEPRECATION")
private fun PackageInfo.keys(): Set<String> {
    val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) signingInfo?.apkContentsSigners else signatures
    return all.orEmpty().mapNotNull { it?.toCharsString() }.toSet()
}

/** Android's own "Update this app?". It also offers to open the app afterwards. */
fun installIntent(context: Context, file: File): Intent =
    Intent(Intent.ACTION_VIEW)
        .setDataAndType(FileProvider.getUriForFile(context, "${context.packageName}.files", file), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

private suspend fun CoreGateway.looksForUpdates(): Boolean? = runCatching { call { settings() }.checkForUpdates }.getOrNull()

/** Looks a little after the start and now and then while the app stays open; the core asks GitHub once a day. */
fun installAppUpdates(app: Application, core: CoreGateway) {
    val updates = AppUpdates.of(app, core)
    if (!updates.state.value.supported) return
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    scope.launch {
        delay(10.seconds)
        while (true) {
            // Off: what the user looked for by hand stays.
            if (core.looksForUpdates() == true) updates.look(asked = false)
            delay(1.hours)
        }
    }
    // Turned off or on again: the line goes and comes with it.
    scope.launch {
        var on = core.looksForUpdates()
        core.events.collect { event ->
            if (event != CoreEvent.SettingsChanged) return@collect
            val now = core.looksForUpdates() ?: return@collect
            if (on != now) updates.look(asked = false)
            on = now
        }
    }
}
