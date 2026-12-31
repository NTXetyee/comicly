package app.comicly.data

import android.app.Activity
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.core.content.edit
import java.util.Locale

/**
 * The app's language: the phone's, or one picked in Settings › Appearance. From Android 13 on it is the
 * system's own per-app setting, so both places show the same; before that Comicly keeps it.
 */
object AppLanguage {
    /** Languages Comicly is written in, by their own names. */
    val choices: List<Pair<String, String>> = listOf("en" to "English", "tr" to "Türkçe")

    private const val PREFS = "device"
    private const val KEY = "language"

    /** "en", "tr", or null to follow the phone. */
    fun picked(context: Context): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.getSystemService(LocaleManager::class.java)?.applicationLocales?.takeIf { !it.isEmpty }?.get(0)?.language
    } else {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
    }

    /** Applies at once; the screen is drawn anew where it was. */
    fun pick(activity: Activity, language: String?) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.getSystemService(LocaleManager::class.java).applicationLocales =
                if (language == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language)
        } else {
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit(commit = true) { putString(KEY, language) }
            // Notifications take their words from the application.
            val app = activity.applicationContext
            val phone = android.content.res.Resources.getSystem().configuration.locales
            val config = Configuration(app.resources.configuration).apply { setLocales(language?.let(LocaleList::forLanguageTags) ?: phone) }
            Locale.setDefault(config.locales[0])
            @Suppress("DEPRECATION")
            app.resources.updateConfiguration(config, app.resources.displayMetrics)
            activity.recreate()
        }
    }

    /** For attachBaseContext, before Android 13. */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return base
        val language = base.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return base
        Locale.setDefault(Locale.forLanguageTag(language))
        // Only the language: everything else follows the screen as it changes.
        return base.createConfigurationContext(Configuration().apply { setLocales(LocaleList.forLanguageTags(language)) })
    }
}
