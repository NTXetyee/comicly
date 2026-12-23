package app.comicly

import android.app.Application
import android.content.Context
import androidx.test.runner.AndroidJUnitRunner

/** Starts every run like a first launch, with the built-in demo sources on (see DevSettings). */
class ComiclyTestRunner : AndroidJUnitRunner() {
    // Not in callApplicationOnCreate(): WorkManager starts before that and has its database open by then.
    override fun newApplication(cl: ClassLoader, className: String, context: Context): Application {
        listOf(context.filesDir, context.cacheDir, context.noBackupFilesDir, context.getExternalFilesDir(null)).forEach { dir ->
            dir?.listFiles()?.forEach { it.deleteRecursively() }
        }
        context.dataDir.resolve("shared_prefs").list()?.forEach { context.deleteSharedPreferences(it.removeSuffix(".xml")) }
        // By name, not through DevSettings: R8 may have inlined that in the app.
        context.getSharedPreferences("dev", Context.MODE_PRIVATE).edit().putBoolean("demo_sources", true).commit()
        return super.newApplication(cl, className, context)
    }
}
