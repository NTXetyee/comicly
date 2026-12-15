package app.comicly.ui.nav

import android.net.Uri
import androidx.compose.runtime.Composable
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
import app.comicly.ui.title.TitleScreen

/** Pages any tab can push: a source (B2–B4), a title (M1) and the source lists (T9). */
class TabNavigator(private val nav: NavHostController) {
    fun openTitle(sourceId: String, key: String) = nav.navigate("title/${Uri.encode(sourceId)}/${Uri.encode(key)}")
    fun openSource(sourceId: String) = nav.navigate("source/${Uri.encode(sourceId)}")
    fun openSourceLists() = nav.navigate(ROUTE_LISTS)
    fun back() {
        nav.popBackStack()
    }
}

private const val ROUTE_ROOT = "root"
private const val ROUTE_LISTS = "lists"

/**
 * One back stack per tab. Re-tapping the tab (F1) pops to [root]; at the root the root screen
 * scrolls itself to the top with its own [OnTabReselected].
 */
@Composable
fun TabNavHost(
    destination: Destination,
    openRequests: kotlinx.coroutines.flow.MutableSharedFlow<Pair<String, String>>? = null,
    root: @Composable (TabNavigator) -> Unit,
) {
    val nav = rememberNavController()
    val navigator = remember(nav) { TabNavigator(nav) }
    OnTabReselected(destination) {
        if (nav.previousBackStackEntry != null) nav.popBackStack(ROUTE_ROOT, inclusive = false)
    }
    if (openRequests != null) {
        androidx.compose.runtime.LaunchedEffect(openRequests) {
            openRequests.collect { (sourceId, key) ->
                openRequests.resetReplayCache()
                navigator.openTitle(sourceId, key)
            }
        }
    }
    NavHost(nav, startDestination = ROUTE_ROOT) {
        composable(ROUTE_ROOT) { root(navigator) }
        composable(
            "source/{sourceId}",
            arguments = listOf(navArgument("sourceId") { type = NavType.StringType }),
        ) { entry ->
            SourceScreen(sourceId = entry.arguments?.getString("sourceId").orEmpty(), navigator = navigator)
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
    }
}
