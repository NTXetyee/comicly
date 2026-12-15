package app.comicly.ui.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.SourceResults
import app.comicly.ui.Destination
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.browse.MangaCard
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme

/** S1 Search: every installed source, preferred first; rows fill in as sources answer. */
@Composable
fun SearchScreen(navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val vm: SearchViewModel = viewModel { SearchViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    OnTabReselected(Destination.Search) { listState.animateScrollToItem(0) }

    TopLevelScaffold(
        title = stringResource(R.string.nav_search),
        header = {
            PillSearchField(state.query, vm::setQuery, stringResource(R.string.search_placeholder), onSearch = vm::search)
            if (state.searching) LinearProgressIndicator(Modifier.fillMaxWidth())
        },
    ) { padding ->
        when {
            state.noSources -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(icon = R.drawable.ic_explore, title = stringResource(R.string.search_no_sources_title), text = stringResource(R.string.search_no_sources_text))
            }
            state.error != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(icon = R.drawable.ic_search, title = stringResource(R.string.source_error_title), text = stringResource(state.error!!))
            }
            state.searched.isEmpty() -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(icon = R.drawable.ic_search, title = stringResource(R.string.search_empty_title), text = stringResource(R.string.search_empty_text))
            }
            else -> LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = padding) {
                items(state.results, key = { it.sourceId }) { results ->
                    SourceResultsRow(results, onOpenSource = { navigator.openSource(results.sourceId) }) { manga ->
                        navigator.openTitle(manga.sourceId, manga.key)
                    }
                }
                if (!state.searching && state.results.all { it.items.isEmpty() }) {
                    item { EmptyState(icon = R.drawable.ic_search, title = stringResource(R.string.source_no_results), text = state.searched) }
                }
            }
        }
    }
}

@Composable
private fun SourceResultsRow(results: SourceResults, onOpenSource: () -> Unit, onOpen: (app.comicly.core.MangaSummary) -> Unit) {
    Column(Modifier.padding(bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                results.sourceName,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            AccentTextButton(stringResource(R.string.search_open_source), onOpenSource)
        }
        when {
            results.error != null -> Text(
                stringResource(R.string.search_source_failed, results.error!!),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            results.items.isEmpty() -> Text(
                stringResource(R.string.source_no_results),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            else -> LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(results.items, key = { it.key }) { manga -> MangaCard(manga, Modifier.width(112.dp)) { onOpen(manga) } }
            }
        }
    }
}
