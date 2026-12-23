package app.comicly

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/** Starts every run like a first launch, with the built-in demo sources on (see DevSettings). */
class ComiclyTestRunner : AndroidJUnitRunner() {
    override fun callApplicationOnCreate(app: Application) {
        listOf(app.filesDir, app.cacheDir, app.noBackupFilesDir, app.getExternalFilesDir(null)).forEach { dir ->
            dir?.listFiles()?.forEach { it.deleteRecursively() }
        }
        app.dataDir.resolve("shared_prefs").list()?.forEach { app.deleteSharedPreferences(it.removeSuffix(".xml")) }
        // By name, not through DevSettings: R8 may have inlined that in the app.
        app.getSharedPreferences("dev", Context.MODE_PRIVATE).edit().putBoolean("demo_sources", true).commit()
        super.callApplicationOnCreate(app)
    }
}
