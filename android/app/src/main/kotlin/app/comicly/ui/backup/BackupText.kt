package app.comicly.ui.backup

import android.content.res.Resources
import androidx.annotation.PluralsRes
import app.comicly.R
import app.comicly.backup.SearchProgress
import app.comicly.core.BackupApp
import app.comicly.core.BackupSummary
import app.comicly.core.ImportResult
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private fun Int.shown(): String = NumberFormat.getIntegerInstance().format(this)

internal fun Resources.counted(@PluralsRes id: Int, count: Int, vararg more: Any): String = getQuantityString(id, count, count.shown(), *more)

/** At most eight names, then how many more. */
private fun Resources.names(names: List<String>): String =
    if (names.size <= 8) names.joinToString(", ") else getString(R.string.import_and_more, names.take(8).joinToString(", "), (names.size - 8).shown())

/** "12 titles, 3 folders": only what there is some of. */
private fun Resources.countsOf(vararg counts: Pair<Int, Int>): String =
    counts.filter { it.second > 0 }.joinToString(", ") { (id, n) -> counted(id, n) }

internal fun longDate(seconds: Long): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).format(Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()))

/** "Mihon or Tachiyomi backup from December 28, 2026". */
fun BackupSummary.title(resources: Resources): String {
    val name = when (app) {
        BackupApp.COMICLY -> "Comicly"
        BackupApp.MIHON -> resources.getString(R.string.import_app_mihon)
        BackupApp.AIDOKU -> "Aidoku"
        BackupApp.PAPERBACK -> "Paperback"
    }
    return createdAt?.let { resources.getString(R.string.import_title_date, name, longDate(it)) } ?: resources.getString(R.string.import_title, name)
}

/** What importing the file would do, one line each. */
fun BackupSummary.lines(resources: Resources, installedSources: Int): List<String> = buildList {
    val all = titles.toInt()
    if (all == 0) {
        add(resources.getString(R.string.import_no_titles))
    } else {
        val counts = resources.countsOf(R.plurals.count_titles to all, R.plurals.count_folders to folders.toInt(), R.plurals.count_read to readChapters.toInt())
        val known = all - newTitles.toInt()
        val there = when (known) {
            0 -> null
            all -> resources.getString(R.string.import_all_known)
            else -> resources.counted(R.plurals.import_known, known)
        }
        add(listOfNotNull(resources.getString(R.string.import_sentence, counts), there).joinToString(" "))
    }
    if (sourceListsAdded.isNotEmpty()) {
        add(resources.getString(if (sourceListsAdded.size == 1) R.string.import_adds_list else R.string.import_adds_lists, sourceListsAdded.joinToString(", ")))
    }
    if (sourcesAdded.isNotEmpty()) add(resources.getString(R.string.import_installs, resources.names(sourcesAdded)))
    if (titlesToMatch > 0u) {
        val text = if (installedSources == 0) R.plurals.import_to_match_no_sources else R.plurals.import_to_match
        add(resources.counted(text, titlesToMatch.toInt(), resources.names(sourcesMissing)))
    }
}

fun ImportResult.title(resources: Resources): String = resources.getString(if (cancelled) R.string.import_done_stopped else R.string.import_done)

/** What the import did, one line each; what didn't work is in `problems`. */
fun ImportResult.lines(resources: Resources): List<String> = buildList {
    val new = if (added == 0u) resources.getString(R.string.import_none_new) else resources.counted(R.plurals.import_new, added.toInt())
    val there = alreadyThere.toInt()
    add(
        when {
            added == 0u && there == 0 -> resources.getString(R.string.import_nothing)
            there == 0 -> resources.getString(R.string.import_sentence, new)
            else -> resources.getQuantityString(R.plurals.import_there, there, new, there.shown())
        },
    )
    if (foldersAdded > 0u || chaptersRead > 0u) {
        add(resources.getString(R.string.import_added, resources.countsOf(R.plurals.count_folders to foldersAdded.toInt(), R.plurals.count_read to chaptersRead.toInt())))
    }
    if (sourcesAdded.isNotEmpty()) add(resources.getString(R.string.import_installed, resources.names(sourcesAdded)))
    if (matched > 0u) add(resources.counted(R.plurals.import_matched, matched.toInt()))
    if (needSource.isNotEmpty()) add(resources.counted(R.plurals.import_need, needSource.size))
}

fun SearchProgress.text(resources: Resources): String =
    resources.getString(R.string.import_searching, done.shown(), total.shown(), found.shown())

/** After Send: how many went, and why the others are still listed. */
fun sentText(resources: Resources, sent: Int, left: Int, tracker: String): String = listOfNotNull(
    if (sent > 0) resources.counted(R.plurals.send_sent, sent) else null,
    if (left > 0) resources.getQuantityString(R.plurals.send_unsure, left, tracker) else null,
).joinToString(" ")
