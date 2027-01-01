package app.comicly.ui.nav

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.downloads.DownloadsLink
import app.comicly.library.UpdatesRequest
import app.comicly.ui.LocalWidthClass
import app.comicly.ui.WidthClass
import androidx.compose.runtime.remember
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.comicly.ui.Destination
import app.comicly.ui.OnTabReselected
import app.comicly.ui.browse.SourceListsPage
import app.comicly.ui.browse.SourceScreen
import app.comicly.ui.downloads.DownloadsScreen
import app.comicly.ui.migration.MoveTitlesScreen
import app.comicly.ui.title.TitleScreen
import app.comicly.ui.updates.UpdatesScreen
import kotlinx.coroutines.flow.MutableSharedFlow

/** Pages any tab can push. The reader and other tabs are [app.comicly.ui.AppNavigator]'s. */
class TabNavigator(private val nav: NavHostController) {
    fun openTitle(sourceId: String, key: String) = nav.navigate("title/${Uri.encode(sourceId)}/${Uri.encode(key)}")
    /** [query] opens the source with that search already run (Search › See all). */
    fun openSource(sourceId: String, query: String = "") = nav.navigate("source/${Uri.encode(sourceId)}?q=${Uri.encode(query)}")
    fun openSourceLists() = nav.navigate(ROUTE_LISTS)
    /** Phones: Updates and Downloads open from the Library's top bar. Tablets have them in the rail. */
    fun openUpdates() = nav.navigate(ROUTE_UPDATES)
    fun openDownloads() = nav.navigate(ROUTE_DOWNLOADS) { launchSingleTop = true }
    /** M10 for several titles at once (one title uses the sheet on its page). */
    fun openMoveTitles(titleIds: List<Long>) = nav.navigate("move/${titleIds.joinToString(",")}")
    fun back() {
        nav.popBackStack()
    }
}

private const val ROUTE_ROOT = "root"
private const val ROUTE_LISTS = "lists"
private const val ROUTE_UPDATES = "updates"
private const val ROUTE_DOWNLOADS = "downloads"

/**
 * One back stack per tab. Re-tapping the tab (F1) pops to [root]; at the root the root screen
 * scrolls itself to the top with its own [OnTabReselected].
 */
@Composable
fun TabNavHost(
    destination: Destination,
    returnTo: MutableSharedFlow<Pair<String, String>>,
    openRequests: MutableSharedFlow<Pair<String, String>>? = null,
    root: @Composable (TabNavigator) -> Unit,
) {
    val nav = rememberNavController()
    val navigator = remember(nav) { TabNavigator(nav) }
    OnTabReselected(destination) {
        if (nav.previousBackStackEntry != null) nav.popBackStack(ROUTE_ROOT, inclusive = false)
    }
    for (requests in listOfNotNull(returnTo, openRequests)) {
        LaunchedEffect(requests) {
            requests.collect { (sourceId, key) ->
                requests.resetReplayCache()
                navigator.openTitle(sourceId, key)
            }
        }
    }
    // A tapped "new chapters" notification: Updates is a rail tab on tablets, a Library page on phones.
    val wide = LocalWidthClass.current != WidthClass.Compact
    if (destination == if (wide) Destination.Updates else Destination.Library) {
        val pending by UpdatesRequest.pending.collectAsStateWithLifecycle()
        LaunchedEffect(pending) {
            if (!pending) return@LaunchedEffect
            UpdatesRequest.done()
            nav.popBackStack(ROUTE_ROOT, inclusive = false)
            if (!wide) navigator.openUpdates()
        }
    }
    // A tapped download notification: the same for Downloads.
    if (destination == if (wide) Destination.Downloads else Destination.Library) {
        val pending by DownloadsLink.requested.collectAsStateWithLifecycle()
        LaunchedEffect(pending) {
            if (!pending) return@LaunchedEffect
            DownloadsLink.consumed()
            nav.popBackStack(ROUTE_ROOT, inclusive = false)
            if (!wide) navigator.openDownloads()
        }
    }
    NavHost(nav, startDestination = ROUTE_ROOT) {
        composable(ROUTE_ROOT) { root(navigator) }
        composable(
            "source/{sourceId}?q={q}",
            arguments = listOf(
                navArgument("sourceId") { type = NavType.StringType },
                navArgument("q") { type = NavType.StringType; defaultValue = "" },
            ),
        ) { entry ->
            SourceScreen(
                sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                navigator = navigator,
                initialQuery = entry.arguments?.getString("q").orEmpty(),
            )
        }
        composable(
            "title/{sourceId}/{key}",
            arguments = listOf(
                navArgument("sourceId") { type = NavType.StringType },
                navArgument("key") { type = NavType.StringType },
            ),
        ) { entry ->
            TitleScreen(
                sourceId = entry.arguments?.getString("sourceId").orEmpty(),
                key = entry.arguments?.getString("key").orEmpty(),
                navigator = navigator,
            )
        }
        composable(ROUTE_LISTS) { SourceListsPage(onBack = navigator::back) }
        composable(ROUTE_UPDATES) { UpdatesScreen(navigator, onBack = navigator::back) }
        composable(ROUTE_DOWNLOADS) { DownloadsScreen(navigator, onBack = navigator::back) }
        composable("move/{ids}", arguments = listOf(navArgument("ids") { type = NavType.StringType })) { entry ->
            val ids = entry.arguments?.getString("ids").orEmpty().split(',').mapNotNull { it.toLongOrNull() }
            MoveTitlesScreen(titleIds = ids, onBack = navigator::back)
        }
    }
}
