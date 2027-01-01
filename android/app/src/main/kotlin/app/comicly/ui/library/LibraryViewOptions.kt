package app.comicly.ui.library

import android.content.Context
import androidx.core.content.edit
import app.comicly.core.LibraryItem
import java.text.Collator

enum class LibrarySort { LAST_READ, TITLE, UNREAD_COUNT }

/**
 * L3 sort and filter. The core's library() has neither and AppSettings has no field for them, so
 * the app sorts and filters the list itself and keeps the choice, as Windows does.
 */
data class LibraryViewOptions(
    val sort: LibrarySort = LibrarySort.LAST_READ,
    val reversed: Boolean = false,
    val onlyUnread: Boolean = false,
    val onlyDownloaded: Boolean = false,
) {
    val filterCount: Int get() = (if (onlyUnread) 1 else 0) + (if (onlyDownloaded) 1 else 0)

    /** [readRank]: position of each title id in history, 0 = read most recently. */
    fun apply(items: List<LibraryItem>, readRank: Map<Long, Int>): List<LibraryItem> {
        val shown = items.filter { (!onlyUnread || it.unreadCount > 0u) && (!onlyDownloaded || it.downloadedCount > 0u) }
        val byName = Collator.getInstance().apply { strength = Collator.SECONDARY }
        val name = Comparator<LibraryItem> { a, b -> byName.compare(a.name, b.name) }
        val order = when (sort) {
            // Read most recently first; never read last, by name.
            LibrarySort.LAST_READ -> compareBy<LibraryItem> { readRank[it.titleId] ?: Int.MAX_VALUE }.then(name)
            LibrarySort.UNREAD_COUNT -> compareByDescending<LibraryItem> { it.unreadCount }.then(name)
            LibrarySort.TITLE -> name
        }
        val sorted = shown.sortedWith(order)
        return if (reversed) sorted.asReversed() else sorted
    }
}

/** Where the choice is kept. */
interface LibraryPrefs {
    var options: LibraryViewOptions

    /** For tests and previews. */
    class InMemory(override var options: LibraryViewOptions = LibraryViewOptions()) : LibraryPrefs

    class Stored(context: Context) : LibraryPrefs {
        private val prefs = context.applicationContext.getSharedPreferences("library-view", Context.MODE_PRIVATE)

        override var options: LibraryViewOptions
            get() = LibraryViewOptions(
                sort = LibrarySort.entries.firstOrNull { it.name == prefs.getString("sort", null) } ?: LibrarySort.LAST_READ,
                reversed = prefs.getBoolean("reversed", false),
                onlyUnread = prefs.getBoolean("unread", false),
                onlyDownloaded = prefs.getBoolean("downloaded", false),
            )
            set(value) = prefs.edit {
                putString("sort", value.sort.name)
                putBoolean("reversed", value.reversed)
                putBoolean("unread", value.onlyUnread)
                putBoolean("downloaded", value.onlyDownloaded)
            }
    }
}
