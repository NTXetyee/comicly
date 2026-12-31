package app.comicly.ui.common

import android.content.res.Resources
import app.comicly.R
import org.json.JSONObject

/**
 * Messages the core writes, in the app's language. The core's are English; res/raw-<language>/core_messages.json
 * has them with their values as {0}, the same table Windows uses.
 */
object CoreMessages {
    private class Table(val language: String, val messages: List<Pair<Regex, String>>)

    @Volatile
    private var table: Table? = null

    private fun of(resources: Resources): Table {
        val language = resources.configuration.locales[0].language
        table?.takeIf { it.language == language }?.let { return it }
        val json = JSONObject(resources.openRawResource(R.raw.core_messages).bufferedReader().use { it.readText() })
        val messages = json.keys().asSequence().map { pattern(it) to json.getString(it) }.toList()
        return Table(language, messages).also { table = it }
    }

    private fun pattern(english: String): Regex {
        val parts = english.split(Regex("\\{\\d+\\}"))
        return Regex(parts.joinToString("(.+?)") { Regex.escape(it) } + "\\.?", RegexOption.DOT_MATCHES_ALL)
    }

    /** The values in a message (names, reasons) can be such messages themselves. */
    fun translate(resources: Resources, message: String): String {
        for ((english, own) in of(resources).messages) {
            val match = english.matchEntire(message) ?: continue
            return Regex("\\{(\\d+)\\}").replace(own) { translate(resources, match.groupValues[it.groupValues[1].toInt() + 1]) }
        }
        return message
    }

    /** "Vol. 1 Ch. 12", as the core keeps chapters in the history. */
    fun chapter(resources: Resources, label: String): String {
        if (resources.configuration.locales[0].language == "en") return label
        return Regex("\\b(Vol|Ch)\\. (\\d[\\d.]*)").replace(label) {
            resources.getString(if (it.groupValues[1] == "Vol") R.string.chapter_volume else R.string.chapter_short, it.groupValues[2])
        }
    }
}
