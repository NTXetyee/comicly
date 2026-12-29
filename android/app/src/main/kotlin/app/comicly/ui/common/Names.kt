package app.comicly.ui.common

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalResources
import app.comicly.R
import app.comicly.core.Chapter
import app.comicly.core.Tracker
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols

/** "Vol. 3 Chapter 98.5 · The Third Gate", with the parts the source gives. */
fun Chapter.displayName(resources: Resources): String {
    val locale = resources.configuration.locales[0]
    fun number(value: Float) = DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale)).format(value)
    val head = listOfNotNull(
        volume?.let { resources.getString(R.string.chapter_volume, number(it)) },
        number?.let { resources.getString(R.string.chapter_numbered, number(it)) },
    ).joinToString(" ")
    // Many sources only repeat the number as the name.
    val name = title?.takeIf { it.isNotBlank() && !(head.isNotEmpty() && it.trim().equals(number?.let { n -> resources.getString(R.string.chapter_numbered, number(n)) }, ignoreCase = true)) }
    return when {
        head.isEmpty() -> name ?: resources.getString(R.string.chapter_untitled)
        name == null -> head
        else -> resources.getString(R.string.chapter_head_titled, head, name)
    }
}

/** "Ch. 98", for places too small for the whole name. */
fun Chapter.shortName(resources: Resources): String {
    val n = number ?: return displayName(resources)
    val locale = resources.configuration.locales[0]
    return resources.getString(R.string.chapter_short, DecimalFormat("0.##", DecimalFormatSymbols.getInstance(locale)).format(n))
}

@Composable
@ReadOnlyComposable
fun chapterName(chapter: Chapter): String = chapter.displayName(LocalResources.current)

/** The tracker's own name (a brand: not translated). */
val Tracker.displayName: String
    get() = when (this) {
        Tracker.ANI_LIST -> "AniList"
        Tracker.MY_ANIME_LIST -> "MyAnimeList"
        Tracker.KITSU -> "Kitsu"
        Tracker.MANGA_UPDATES -> "MangaUpdates"
        Tracker.MANGA_BAKA -> "MangaBaka"
        else -> name
    }
