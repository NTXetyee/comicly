package app.comicly.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.R
import app.comicly.data.CoreGateway
import app.comicly.ui.library.LibraryScreen
import app.comicly.ui.browse.BrowseScreen
import app.comicly.ui.history.HistoryScreen
import app.comicly.ui.nav.TabNavHost
import app.comicly.ui.search.SearchScreen
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.settings.SettingsScreen
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

val LocalCoreGateway = staticCompositionLocalOf<CoreGateway> { error("CoreGateway not provided") }

/** App-wide appearance state (theme + grid columns), shared with Settings › Appearance. */
val LocalAppearance = staticCompositionLocalOf<AppearanceViewModel?> { null }

/** Re-taps of the tab that is already selected (F1). Screens react with [OnTabReselected]. */
val LocalTabReselect = staticCompositionLocalOf<SharedFlow<Destination>> { MutableSharedFlow() }

/**
 * Runs [action] when [destination]'s tab is tapped while already selected: pop the tab to its
 * root if it shows a sub-page, otherwise scroll to the top.
 */
@Composable
fun OnTabReselected(destination: Destination, action: suspend () -> Unit) {
    val flow = LocalTabReselect.current
    val latest by rememberUpdatedState(action)
    LaunchedEffect(flow, destination) {
        flow.filter { it == destination }.collect { latest() }
    }
}

/** Shows a snackbar from anywhere in the app. */
val LocalShowMessage = staticCompositionLocalOf<(String) -> Unit> { {} }

/** Window width class used for layout decisions (design chapter 9). */
enum class WidthClass { Compact, Medium, Expanded }

val LocalWidthClass = staticCompositionLocalOf { WidthClass.Compact }

fun widthClassOf(width: Dp): WidthClass = when {
    width >= 840.dp -> WidthClass.Expanded
    width >= 600.dp -> WidthClass.Medium
    else -> WidthClass.Compact
}

/**
 * Top-level destinations (design 2.1/2.2). Phones show the five shared ones in a navigation bar;
 * tablets add Updates and Downloads in a navigation rail with a Resume button.
 */
enum class Destination(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
    val wideOnly: Boolean = false,
) {
    Library(R.string.nav_library, R.drawable.ic_collections_bookmark, R.drawable.ic_collections_bookmark_fill),
    Updates(R.string.nav_updates, R.drawable.ic_notifications, R.drawable.ic_notifications_fill, wideOnly = true),
    Downloads(R.string.nav_downloads, R.drawable.ic_download, R.drawable.ic_download_fill, wideOnly = true),
    Browse(R.string.nav_browse, R.drawable.ic_explore, R.drawable.ic_explore_fill),
    History(R.string.nav_history, R.drawable.ic_history, R.drawable.ic_history_fill),
    Search(R.string.nav_search, R.drawable.ic_search, R.drawable.ic_search_fill),
    Settings(R.string.nav_settings, R.drawable.ic_settings, R.drawable.ic_settings_fill),
}

@Composable
fun ComiclyApp(modifier: Modifier = Modifier) {
    val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    val widthClass = widthClassOf(windowWidth)
    val wide = widthClass != WidthClass.Compact

    var railExpanded by rememberSaveable { mutableStateOf(false) }
    val suiteType = when {
        !wide -> NavigationSuiteType.ShortNavigationBarCompact
        railExpanded -> NavigationSuiteType.WideNavigationRailExpanded
        else -> NavigationSuiteType.WideNavigationRailCollapsed
    }

    var selected by rememberSaveable { mutableStateOf(Destination.Library) }
    // Updates/Downloads live in the Library's toolbar on phones; fall back if the window shrinks.
    val current = if (!wide && selected.wideOnly) Destination.Library else selected

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val showMessage: (String) -> Unit = remember(snackbar, scope) {
        { message ->
            scope.launch {
                snackbar.currentSnackbarData?.dismiss()
                snackbar.showSnackbar(message)
            }
        }
    }
    val stateHolder = rememberSaveableStateHolder()
    val reselect = remember { MutableSharedFlow<Destination>(extraBufferCapacity = 1) }
    val resumeLabel = stringResource(R.string.nav_resume)
    val showResume = LocalAppearance.current?.settings?.collectAsStateWithLifecycle()?.value?.resumeButton ?: true
    val nothingToResume = stringResource(R.string.nothing_to_resume)
    val core = LocalCoreGateway.current
    // Rail Resume: switch to Library and open the last opened title there (replay 1 so the
    // Library tab gets it after it composes).
    val openInLibrary = remember { MutableSharedFlow<Pair<String, String>>(replay = 1) }
    val resume: () -> Unit = {
        scope.launch {
            val last = runCatching { core.history(1, 0).firstOrNull() }.getOrNull()
            if (last == null) {
                showMessage(nothingToResume)
            } else {
                selected = Destination.Library
                openInLibrary.emit(last.sourceId to last.key)
            }
        }
    }

    NavigationSuiteScaffold(
        modifier = modifier,
        navigationSuiteType = suiteType,
        navigationItems = {
            Destination.entries.filter { wide || !it.wideOnly }.forEach { destination ->
                val isSelected = destination == current
                NavigationSuiteItem(
                    selected = isSelected,
                    onClick = {
                        if (destination == current) reselect.tryEmit(destination) else selected = destination
                    },
                    icon = {
                        Icon(
                            painterResource(if (isSelected) destination.selectedIcon else destination.icon),
                            contentDescription = null,
                        )
                    },
                    label = { Text(stringResource(destination.label)) },
                    navigationSuiteType = suiteType,
                    modifier = Modifier.testTag("nav_${destination.name}"),
                )
            }
        },
        primaryActionContent = {
            if (wide) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(onClick = { railExpanded = !railExpanded }) {
                        Icon(
                            painterResource(R.drawable.ic_menu),
                            contentDescription = stringResource(
                                if (railExpanded) R.string.nav_collapse_rail else R.string.nav_expand_rail,
                            ),
                        )
                    }
                    if (!showResume) {
                        // Resume button turned off in Settings › Library.
                    } else if (railExpanded) {
                        ExtendedFloatingActionButton(
                            onClick = resume,
                            icon = { Icon(painterResource(R.drawable.ic_play_arrow_fill), contentDescription = null) },
                            text = { Text(resumeLabel) },
                        )
                    } else {
                        FloatingActionButton(onClick = resume) {
                            Icon(painterResource(R.drawable.ic_play_arrow_fill), contentDescription = resumeLabel)
                        }
                    }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize()) {
            CompositionLocalProvider(
                LocalShowMessage provides showMessage,
                LocalTabReselect provides reselect,
                LocalWidthClass provides widthClass,
            ) {
                stateHolder.SaveableStateProvider(current.name) {
                    when (current) {
                        Destination.Library -> TabNavHost(Destination.Library, openRequests = openInLibrary) { nav ->
                            LibraryScreen(nav, onBrowse = { selected = Destination.Browse })
                        }
                        Destination.Updates -> app.comicly.ui.common.SimpleEmptyTab(Destination.Updates, R.string.updates_empty_title, R.string.updates_empty_text)
                        Destination.Downloads -> app.comicly.ui.common.SimpleEmptyTab(Destination.Downloads, R.string.downloads_empty_title, R.string.downloads_empty_text)
                        Destination.Browse -> TabNavHost(Destination.Browse) { BrowseScreen(it) }
                        Destination.History -> TabNavHost(Destination.History) { HistoryScreen(it) }
                        Destination.Search -> TabNavHost(Destination.Search) { SearchScreen(it) }
                        Destination.Settings -> SettingsScreen()
                    }
                }
            }
            SnackbarHost(
                snackbar,
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(bottom = 8.dp),
            )
        }
    }
}
