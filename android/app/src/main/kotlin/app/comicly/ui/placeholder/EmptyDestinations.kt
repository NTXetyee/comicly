package app.comicly.ui.placeholder

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.comicly.R
import app.comicly.ui.Destination
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.OnTabReselected
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.TopLevelScaffold

// Browse, History, Search, Updates and Downloads have nothing to show until sources land in M1;
// each shows its own empty state.

@Composable
private fun EmptyDestination(
    destination: Destination,
    title: String,
    @DrawableRes icon: Int,
    emptyTitle: String,
    emptyText: String,
    action: Pair<String, () -> Unit>? = null,
    header: @Composable () -> Unit = {},
) {
    val scroll = rememberScrollState()
    OnTabReselected(destination) { scroll.animateScrollTo(0) }
    TopLevelScaffold(title = title, header = { header() }) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmptyState(icon = icon, title = emptyTitle, text = emptyText, primaryAction = action)
        }
    }
}

@Composable
fun BrowseScreen() {
    val show = LocalShowMessage.current
    val coming = stringResource(R.string.sources_coming)
    EmptyDestination(
        destination = Destination.Browse,
        title = stringResource(R.string.nav_browse),
        icon = R.drawable.ic_explore,
        emptyTitle = stringResource(R.string.browse_empty_title),
        emptyText = stringResource(R.string.browse_empty_text),
        action = stringResource(R.string.browse_add_list) to { show(coming) },
    )
}

@Composable
fun HistoryScreen() = EmptyDestination(
    destination = Destination.History,
    title = stringResource(R.string.nav_history),
    icon = R.drawable.ic_history,
    emptyTitle = stringResource(R.string.history_empty_title),
    emptyText = stringResource(R.string.history_empty_text),
)

@Composable
fun SearchScreen() {
    var query by rememberSaveable { mutableStateOf("") }
    EmptyDestination(
        destination = Destination.Search,
        title = stringResource(R.string.nav_search),
        icon = R.drawable.ic_search,
        emptyTitle = stringResource(R.string.search_empty_title),
        emptyText = stringResource(R.string.search_empty_text),
        header = {
            PillSearchField(query, { query = it }, stringResource(R.string.search_placeholder))
        },
    )
}

@Composable
fun UpdatesScreen() = EmptyDestination(
    destination = Destination.Updates,
    title = stringResource(R.string.nav_updates),
    icon = R.drawable.ic_notifications,
    emptyTitle = stringResource(R.string.updates_empty_title),
    emptyText = stringResource(R.string.updates_empty_text),
)

@Composable
fun DownloadsScreen() = EmptyDestination(
    destination = Destination.Downloads,
    title = stringResource(R.string.nav_downloads),
    icon = R.drawable.ic_download,
    emptyTitle = stringResource(R.string.downloads_empty_title),
    emptyText = stringResource(R.string.downloads_empty_text),
)
