package app.comicly.ui

import android.net.Uri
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteItem
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteScaffold
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.comicly.R
import app.comicly.appupdate.rememberAppUpdates
import app.comicly.data.CoreGateway
import app.comicly.downloads.DownloadsLink
import app.comicly.files.OWN_FILES
import app.comicly.files.OwnFilesResult
import app.comicly.library.UpdatesRequest
import app.comicly.ui.browse.BrowseScreen
import app.comicly.ui.common.LanguageLabels
import app.comicly.ui.downloads.DownloadsScreen
import app.comicly.ui.history.HistoryScreen
import app.comicly.ui.library.LibraryScreen
import app.comicly.ui.nav.TabNavHost
import app.comicly.ui.reader.ReaderScreen
import app.comicly.ui.search.SearchScreen
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.settings.SettingsPage
import app.comicly.ui.settings.SettingsScreen
import app.comicly.ui.updates.UpdatesScreen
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

/** Material's collapsed wide navigation rail. */
private val RailWidth = 96.dp

private const val ROUTE_MAIN = "main"
private const val ROUTE_READER = "reader/{sourceId}/{mangaKey}?chapter={chapter}&page={page}&fromTitle={fromTitle}"

/** The tabs, and the reader over them (the only page that hides the navigation bar and rail). */
@Composable
fun ComiclyApp(modifier: Modifier = Modifier) {
    val core = LocalCoreGateway.current
    LaunchedEffect(core) { LanguageLabels.of(core).keepFresh() }
    val nav = rememberNavController()
    // A tapped notification closes the reader; MainTabs picks the tab, TabNavHost the page.
    val openUpdates = UpdatesRequest.pending.collectAsStateWithLifecycle().value
    LaunchedEffect(openUpdates) { if (openUpdates) nav.popBackStack(ROUTE_MAIN, inclusive = false) }
    val openDownloads = DownloadsLink.requested.collectAsStateWithLifecycle().value
    LaunchedEffect(openDownloads) { if (openDownloads) nav.popBackStack(ROUTE_MAIN, inclusive = false) }
    // "Return to title" for a reader that wasn't opened from the title's page: it opens in the tab in front.
    val returnTo = remember { MutableSharedFlow<Pair<String, String>>(replay = 1) }
    NavHost(nav, startDestination = ROUTE_MAIN, modifier = modifier) {
        composable(ROUTE_MAIN) { MainTabs(nav, returnTo) }
        composable(
            ROUTE_READER,
            arguments = listOf(
                navArgument("sourceId") { type = NavType.StringType },
                navArgument("mangaKey") { type = NavType.StringType },
                navArgument("chapter") { type = NavType.StringType; nullable = true },
                navArgument("page") { type = NavType.IntType; defaultValue = -1 },
                navArgument("fromTitle") { type = NavType.BoolType; defaultValue = false },
            ),
        ) { entry ->
            val args = entry.arguments
            ReaderScreen(
                request = ReaderRequest(
                    sourceId = args?.getString("sourceId").orEmpty(),
                    mangaKey = args?.getString("mangaKey").orEmpty(),
                    chapterKey = args?.getString("chapter"),
                    page = args?.getInt("page", -1)?.takeIf { it >= 0 },
                ),
                onClose = { nav.popBackStack(ROUTE_MAIN, inclusive = false) },
                onReturnToTitle = {
                    if (args?.getBoolean("fromTitle") != true) {
                        returnTo.tryEmit(args?.getString("sourceId").orEmpty() to args?.getString("mangaKey").orEmpty())
                    }
                    nav.popBackStack(ROUTE_MAIN, inclusive = false)
                },
            )
        }
    }
}

private fun NavHostController.openReader(request: ReaderRequest) {
    val query = listOfNotNull(
        request.chapterKey?.let { "chapter=${Uri.encode(it)}" },
        request.page?.let { "page=$it" },
        "fromTitle=true".takeIf { request.fromTitle },
    ).joinToString("&", prefix = "?").takeIf { it.length > 1 }.orEmpty()
    navigate("reader/${Uri.encode(request.sourceId)}/${Uri.encode(request.mangaKey)}$query") { launchSingleTop = true }
}

/** Shows messages one at a time (the newest wins) in [host]. */
@Composable
fun rememberShowMessage(host: SnackbarHostState): (String) -> Unit {
    val scope = rememberCoroutineScope()
    return remember(host, scope) {
        { message ->
            scope.launch {
                host.currentSnackbarData?.dismiss()
                host.showSnackbar(message)
            }
        }
    }
}

/**
 * A tab's name on one line. Under an icon there is no room for the largest text sizes ("Brows-e"), so it grows
 * less than the pages do, as in Android's own apps.
 */
@Composable
private fun TabLabel(text: String, roomy: Boolean) {
    val density = LocalDensity.current
    val scale = if (roomy) density.fontScale else density.fontScale.coerceAtMost(1.3f)
    CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
        Text(text, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MainTabs(appNav: NavHostController, returnTo: MutableSharedFlow<Pair<String, String>>) {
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
    val openUpdates = UpdatesRequest.pending.collectAsStateWithLifecycle().value
    LaunchedEffect(openUpdates) { if (openUpdates) selected = if (wide) Destination.Updates else Destination.Library }
    val openDownloads = DownloadsLink.requested.collectAsStateWithLifecycle().value
    LaunchedEffect(openDownloads) { if (openDownloads) selected = if (wide) Destination.Downloads else Destination.Library }

    val snackbar = remember { SnackbarHostState() }
    val showMessage = rememberShowMessage(snackbar)
    val scope = rememberCoroutineScope()
    val stateHolder = rememberSaveableStateHolder()
    val reselect = remember { MutableSharedFlow<Destination>(extraBufferCapacity = 1) }
    val resumeLabel = stringResource(R.string.nav_resume)
    val showResume = LocalAppearance.current?.settings?.collectAsStateWithLifecycle()?.value?.resumeButton ?: true
    val nothingToResume = stringResource(R.string.nothing_to_resume)
    val core = LocalCoreGateway.current
    val newVersion = rememberAppUpdates().state.collectAsStateWithLifecycle().value.update != null
    // Replay 1, so a tab that isn't composed yet gets its request once it is.
    val openInLibrary = remember { MutableSharedFlow<Pair<String, String>>(replay = 1) }
    val openInSettings = remember { MutableSharedFlow<SettingsPage>(replay = 1) }
    val navigator = remember(appNav) {
        object : AppNavigator {
            override fun openReader(request: ReaderRequest) {
                // Going on reading a title without a source leads to its page, which says what to do.
                if (request.chapterKey != null || request.fromTitle) return appNav.openReader(request)
                scope.launch {
                    val opens = runCatching { core.canResume(request.sourceId, request.mangaKey) }.getOrDefault(true)
                    when {
                        opens -> appNav.openReader(request)
                        // Settings has no pages for titles.
                        selected == Destination.Settings -> openTitle(request.sourceId, request.mangaKey)
                        else -> returnTo.tryEmit(request.sourceId to request.mangaKey)
                    }
                }
            }
            override fun openSettings(page: SettingsPage) {
                selected = Destination.Settings
                openInSettings.tryEmit(page)
            }
            override fun openTitle(sourceId: String, key: String) {
                selected = Destination.Library
                openInLibrary.tryEmit(sourceId to key)
            }
            override fun openTab(destination: Destination) {
                selected = destination
            }
        }
    }
    OwnFilesResult(
        onTitle = { key ->
            appNav.popBackStack(ROUTE_MAIN, inclusive = false)
            navigator.openTitle(OWN_FILES, key)
        },
        onLibrary = {
            appNav.popBackStack(ROUTE_MAIN, inclusive = false)
            selected = Destination.Library
        },
    )
    // Rail Resume: straight into the reader where the last read title was left.
    val resume: () -> Unit = {
        scope.launch {
            val last = runCatching { core.history(1, 0).firstOrNull() }.getOrNull()
            if (last == null) showMessage(nothingToResume) else navigator.openReader(ReaderRequest(last.sourceId, last.key))
        }
    }

    val updateLabel = stringResource(R.string.update_badge_cd)
    NavigationSuiteScaffold(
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
                    label = { TabLabel(stringResource(destination.label), roomy = railExpanded) },
                    badge = if (newVersion && destination == Destination.Settings) {
                        { Badge(containerColor = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { contentDescription = updateLabel }) }
                    } else {
                        null
                    },
                    navigationSuiteType = suiteType,
                    modifier = Modifier.testTag("nav_${destination.name}"),
                )
            }
        },
        primaryActionContent = {
            if (wide) {
                // The rail lines its header up with the expanded items; collapsed, the button is centred.
                Column(
                    Modifier.then(if (railExpanded) Modifier else Modifier.width(RailWidth)),
                    horizontalAlignment = if (railExpanded) Alignment.Start else Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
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
                LocalAppNavigator provides navigator,
                LocalTabReselect provides reselect,
                LocalWidthClass provides widthClass,
            ) {
                stateHolder.SaveableStateProvider(current.name) {
                    when (current) {
                        Destination.Library -> TabNavHost(Destination.Library, returnTo, openRequests = openInLibrary) { nav ->
                            LibraryScreen(nav, onBrowse = { selected = Destination.Browse })
                        }
                        Destination.Updates -> TabNavHost(Destination.Updates, returnTo) { UpdatesScreen(it, onBack = null) }
                        Destination.Downloads -> TabNavHost(Destination.Downloads, returnTo) { DownloadsScreen(it, onBack = null) }
                        Destination.Browse -> TabNavHost(Destination.Browse, returnTo) { BrowseScreen(it) }
                        Destination.History -> TabNavHost(Destination.History, returnTo) { HistoryScreen(it) }
                        Destination.Search -> TabNavHost(Destination.Search, returnTo) { SearchScreen(it) }
                        Destination.Settings -> SettingsScreen(openRequests = openInSettings)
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
