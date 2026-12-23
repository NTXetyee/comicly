package app.comicly

import android.app.Application
import android.util.Log
import app.comicly.core.Core
import app.comicly.core.CoreConfig
import app.comicly.data.CoreGateway
import app.comicly.data.DevSettings
import app.comicly.library.installLibraryRefresh

class ComiclyApplication : Application() {
    /** The opened core, or null if it failed to open (see [coreError]). */
    var core: CoreGateway? = null
        private set
    var coreError: Throwable? = null
        private set

    override fun onCreate() {
        super.onCreate()
        // Opening is a quick local SQLite open + migration; everything after this runs off the
        // main thread through CoreGateway.
        try {
            // Demo sources only in debug and test builds, behind Settings › Advanced › Developer.
            val demo = BuildConfig.DEV_TOOLS && DevSettings.demoSources(this)
            core = CoreGateway(Core(CoreConfig(dataDir = filesDir.absolutePath, demoSources = demo)))
            installLibraryRefresh(this, core!!)
        } catch (t: Throwable) {
            coreError = t
            Log.e("Comicly", "Could not open the core", t)
        }
    }
}
