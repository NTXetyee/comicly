package app.comicly.data

import android.content.Context
import androidx.core.content.edit

/**
 * Developer options for debug builds only (Settings › Advanced). Kept outside the core on
 * purpose: they configure how the core is opened, before it exists.
 */
object DevSettings {
    private const val PREFS = "dev"
    private const val DEMO_SOURCES = "demo_sources"

    fun demoSources(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(DEMO_SOURCES, false)

    fun setDemoSources(context: Context, enabled: Boolean) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putBoolean(DEMO_SOURCES, enabled) }
}
