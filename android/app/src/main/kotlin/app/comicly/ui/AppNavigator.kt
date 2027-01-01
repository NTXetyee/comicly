package app.comicly.ui

import androidx.compose.runtime.staticCompositionLocalOf
import app.comicly.ui.settings.SettingsPage

/**
 * What the reader opens. Without a [chapterKey] it opens where the user left off (the core's
 * resume point); without a [page] it opens at the chapter's saved page.
 */
data class ReaderRequest(
    val sourceId: String,
    val mangaKey: String,
    val chapterKey: String? = null,
    val page: Int? = null,
    /** Opened from the title's own page, which is still there underneath. */
    val fromTitle: Boolean = false,
)

/** Navigation that leaves the current tab. Pages inside a tab use [app.comicly.ui.nav.TabNavigator]. */
interface AppNavigator {
    /** Opens the reader over everything. Back returns to the screen it was opened from. */
    fun openReader(request: ReaderRequest)

    /** Opens the Settings tab at [page]. */
    fun openSettings(page: SettingsPage)

    /** Opens a title's page in the Library tab (notifications, the rail's Resume). */
    fun openTitle(sourceId: String, key: String)

    fun openTab(destination: Destination)
}

val LocalAppNavigator = staticCompositionLocalOf<AppNavigator> {
    object : AppNavigator {
        override fun openReader(request: ReaderRequest) = Unit
        override fun openSettings(page: SettingsPage) = Unit
        override fun openTitle(sourceId: String, key: String) = Unit
        override fun openTab(destination: Destination) = Unit
    }
}
