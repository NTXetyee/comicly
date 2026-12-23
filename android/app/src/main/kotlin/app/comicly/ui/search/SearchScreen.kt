package app.comicly.ui.search

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.MangaSummary
import app.comicly.ui.Destination
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.browse.LimeFilterChip
import app.comicly.ui.browse.MangaCard
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.common.text
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme

/** S1 Search: library matches first, then every installed source; rows fill in as sources answer. */
@Composable
fun SearchScreen(navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val vm: SearchViewModel = viewModel { SearchViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    OnTabReselected(Destination.Search) { listState.animateScrollToItem(0) }
    val focus = LocalFocusManager.current
    // A new search starts at the top; coming back from a title keeps the place.
    var shownQuery by rememberSaveable { mutableStateOf(state.searched) }
    LaunchedEffect(state.searched, state.scope) {
        if (state.searched != shownQuery) listState.scrollToItem(0)
        shownQuery = state.searched
    }

    TopLevelScaffold(
        title = stringResource(R.string.nav_search),
        header = {
            PillSearchField(state.query, vm::setQuery, stringResource(R.string.search_placeholder), onSearch = {
                focus.clearFocus()
                vm.search()
            })
            if (state.searched.isNotEmpty()) {
                Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LimeFilterChip(state.scope == SearchScope.ALL, stringResource(R.string.search_scope_all), { vm.setScope(SearchScope.ALL) })
                    LimeFilterChip(state.scope == SearchScope.LIBRARY, stringResource(R.string.search_scope_library), { vm.setScope(SearchScope.LIBRARY) })
                }
            }
        },
    ) { padding ->
        val open: (MangaSummary) -> Unit = { navigator.openTitle(it.sourceId, it.key) }
        val failed = state.error
        when {
            state.searched.isEmpty() || failed != null -> Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                EmptyState(
                    icon = R.drawable.ic_search,
                    title = stringResource(if (failed == null) R.string.search_start_title else R.string.source_error_title),
                    text = failed?.text() ?: stringResource(R.string.search_start_text),
                )
            }
            else -> LazyColumn(Modifier.fillMaxSize().testTag("search_results"), state = listState, contentPadding = padding) {
                val libraryOnly = state.scope == SearchScope.LIBRARY
                if (state.library.isNotEmpty() || libraryOnly) {
                    item(key = "library", contentType = "section") {
                        SectionHeader(stringResource(R.string.search_in_library), resultCount(state.library.size))
                        ResultRow(state.library, open)
                    }
                }
                if (!libraryOnly) {
                    // Sources still searching or with something to show keep their place.
                    items(state.results.filter { it.loading || it.items.isNotEmpty() }, key = { it.sourceId }, contentType = { "section" }) { section ->
                        SectionHeader(
                            name = section.name,
                            status = if (section.loading) stringResource(R.string.search_searching) else resultCount(section.items.size),
                            seeAll = if (section.items.isEmpty()) null else ({ navigator.openSource(section.sourceId, state.searched) }),
                        )
                        ResultRow(section.items, open)
                    }
                    items(state.results.filter { it.error != null && it.items.isEmpty() }, key = { it.sourceId }, contentType = { "error" }) { section ->
                        ErrorRow(section) { navigator.openSource(section.sourceId, state.searched) }
                    }
                    val nothing = state.results.filter { it.nothing }
                    if (nothing.isNotEmpty()) {
                        item(key = "nothing", contentType = "note") { Note(stringResource(R.string.search_nothing_from, nothing.joinToString { it.name })) }
                    }
                    if (state.noSources) {
                        item(key = "no-sources", contentType = "note") { Note(stringResource(R.string.search_no_sources)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun resultCount(count: Int): String = pluralStringResource(R.plurals.search_results, count, count)

@Composable
private fun SectionHeader(name: String, status: String, seeAll: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (seeAll != null) {
            val label = stringResource(R.string.search_see_all_cd, name)
            AccentTextButton(stringResource(R.string.search_see_all), seeAll, Modifier.semantics { contentDescription = label })
        }
    }
}

@Composable
private fun ResultRow(items: List<MangaSummary>, onOpen: (MangaSummary) -> Unit) {
    if (items.isEmpty()) return
    LazyRow(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(items, key = { it.sourceId + it.key }, contentType = { "cover" }) { manga -> MangaCard(manga, Modifier.width(112.dp)) { onOpen(manga) } }
    }
}

@Composable
private fun ErrorRow(section: SearchSection, onOpen: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.search_source_open_cd, section.name), onClick = onOpen)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(section.name, style = MaterialTheme.typography.titleMedium)
            Text(section.error?.text().orEmpty(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        }
        Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = null, tint = ComiclyTheme.colors.accentText)
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}
