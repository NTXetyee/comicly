package app.comicly

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import app.comicly.appupdate.installAppUpdates
import app.comicly.backup.installAutomaticBackups
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.data.AppLanguage
import app.comicly.data.CoreGateway
import app.comicly.data.DevSettings
import app.comicly.data.SourceImages
import app.comicly.devicesync.installDeviceSync
import app.comicly.downloads.DownloadsRuntime
import app.comicly.files.installOwnFiles
import app.comicly.library.LibraryRefresher
import app.comicly.library.installLibraryRefresh
import app.comicly.tracking.Tracking
import app.comicly.upscale.installUpscaling
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader

class ComiclyApplication : Application(), SingletonImageLoader.Factory {
    /** The opened core, or null if it failed to open (see [coreError]). */
    var core: CoreGateway? = null
        private set
    var coreError: Throwable? = null
        private set
    /** Tracker tokens, sign-ins and syncs; null when the core didn't open. */
    var tracking: Tracking? = null
        private set

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        // The upscaling test has a process of its own; only the app's may open the library.
        if (!isMainProcess()) return
        // Opening is a quick local SQLite open + migration; everything after this runs off the
        // main thread through CoreGateway.
        try {
            // Demo sources only in debug and test builds, behind Settings › Advanced › Developer.
            val demo = BuildConfig.DEV_TOOLS && DevSettings.demoSources(this)
            core = CoreGateway(Core(CoreConfig(dataDir = filesDir.absolutePath, demoSources = demo)))
            installLibraryRefresh(this, core!!)
            installUpscaling(this, core!!)
            installAutomaticBackups(this, core!!)
            installOwnFiles(this, core!!)
            installDeviceSync(this, core!!)
            installAppUpdates(this, core!!)
            DownloadsRuntime.start(this, core!!)
            tracking = Tracking(this, core!!).also {
                it.restoreTokens()
                it.watch(this)
            }
            // A library refresh reads the tracker's list first.
            LibraryRefresher.of(core!!).trackerPull = { force -> tracking?.sync?.sync(force) }
        } catch (t: Throwable) {
            coreError = t
            Log.e("Comicly", "Could not open the core", t)
        }
    }

    /** The loader for covers. */
    override fun newImageLoader(context: PlatformContext): ImageLoader = SourceImages.loader(context, core)

    private fun isMainProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            getProcessName()
        } else {
            getSystemService(ActivityManager::class.java).runningAppProcesses?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        return name == null || name == packageName
    }
}
