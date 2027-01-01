package app.comicly.ui.browse

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.CoverTitle
import app.comicly.core.Filter
import app.comicly.core.FilterKind
import app.comicly.core.FilterValue
import app.comicly.core.MangaSummary
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoverBadge
import app.comicly.ui.common.CoverCard
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.spokenLanguage
import app.comicly.ui.common.text
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.theme.ComiclyTheme

/** B2–B4: a source's home with listings, search and filters. */
@Composable
fun SourceScreen(sourceId: String, navigator: TabNavigator, initialQuery: String = "") {
    val core = LocalCoreGateway.current
    val vm: SourceViewModel = viewModel(key = "source-$sourceId") { SourceViewModel(core, sourceId, initialQuery) }
    val state by vm.state.collectAsStateWithLifecycle()
    var showFilters by rememberSaveable { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val colors = MaterialTheme.colorScheme

    // Infinite scroll: load the next page near the end.
    val nearEnd by remember {
        derivedStateOf {
            val info = gridState.layoutInfo
            info.totalItemsCount > 0 && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 6
        }
    }
    LaunchedEffect(nearEnd, state.items.size) { if (nearEnd) vm.loadMore() }
    // A new listing or search starts at the top; coming back from a title keeps the place.
    var shownRequest by rememberSaveable { mutableIntStateOf(state.request) }
    LaunchedEffect(state.request) {
        if (state.request != shownRequest) gridState.scrollToItem(0)
        shownRequest = state.request
    }

    Scaffold(
        containerColor = colors.surface,
        topBar = {
            Column {
                TopAppBar(
                    title = { Text(state.name) },
                    navigationIcon = {
                        IconButton(onClick = navigator::back) {
                            Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                        }
                    },
                    actions = {
                        if (state.filters.isNotEmpty()) {
                            IconButton(onClick = { showFilters = true }) {
                                val count = state.activeFilterCount
                                val label = if (count > 0) {
                                    pluralStringResource(R.plurals.source_filters_on, count, count)
                                } else {
                                    stringResource(R.string.source_filters)
                                }
                                BadgedBox(
                                    badge = {
                                        if (count > 0) Badge(containerColor = ComiclyTheme.colors.unread, contentColor = ComiclyTheme.colors.onUnread) { Text(count.toString()) }
                                    },
                                ) {
                                    Icon(painterResource(R.drawable.ic_filter_list), contentDescription = label)
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
                )
                PillSearchField(
                    value = state.query,
                    onValueChange = vm::setQuery,
                    placeholder = stringResource(R.string.source_search, state.name),
                    onSearch = vm::search,
                )
                if (state.listings.isNotEmpty()) {
                    Row(
                        Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.listings.forEach { listing ->
                            LimeFilterChip(selected = state.listingId == listing.id, label = listing.name, onClick = { vm.selectListing(listing.id) })
                        }
                    }
                }
            }
        },
    ) { padding ->
        val failed = state.error
        when {
            failed != null && state.items.isEmpty() -> Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                EmptyState(
                    icon = R.drawable.ic_explore,
                    title = stringResource(R.string.source_error_title),
                    text = failed.text(),
                    primaryAction = stringResource(R.string.retry) to vm::retry,
                )
            }
            !state.loading && state.items.isEmpty() && !state.hasNext -> Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
                EmptyState(
                    icon = R.drawable.ic_search,
                    title = stringResource(R.string.source_nothing_found_title),
                    text = stringResource(R.string.source_nothing_found_text),
                )
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(112.dp),
                state = gridState,
                contentPadding = PaddingValues(
                    start = 12.dp,
                    end = 12.dp,
                    top = padding.calculateTopPadding() + 4.dp,
                    bottom = padding.calculateBottomPadding() + 24.dp,
                ),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize().testTag("source_grid"),
            ) {
                items(state.items, key = { it.key }, contentType = { "cover" }) { manga ->
                    MangaCard(manga) { navigator.openTitle(manga.sourceId, manga.key) }
                }
                if (state.loading) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "loading") {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = ComiclyTheme.colors.accentText)
                        }
                    }
                } else if (failed != null) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "error") {
                        Column(Modifier.fillMaxWidth().padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(failed.text(), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                            AccentTextButton(stringResource(R.string.retry), vm::retry)
                        }
                    }
                }
            }
        }
    }

    if (showFilters) {
        // Fully open, or the Apply button would start below the screen.
        ModalBottomSheet(onDismissRequest = { showFilters = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            FilterSheet(
                filters = state.filters,
                values = state.values,
                onChange = vm::setFilter,
                onClear = vm::clearFilter,
                onReset = vm::resetFilters,
                onApply = {
                    showFilters = false
                    vm.search()
                },
            )
        }
    }
}

/** Browse/search result card: cover, title below, "In library" badge. */
@Composable
fun MangaCard(manga: MangaSummary, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val inLibrary = stringResource(R.string.badge_in_library)
    CoverCard(
        sourceId = manga.sourceId,
        title = manga.title,
        coverUrl = manga.coverUrl,
        description = listOfNotNull(manga.title, spokenLanguage(manga.sourceId, manga.key), inLibrary.takeIf { manga.inLibrary != null }).joinToString(", "),
        mangaKey = manga.key,
        onClick = onClick,
        coverTitle = CoverTitle.BELOW,
        badges = if (manga.inLibrary != null) listOf(CoverBadge(inLibrary, accent = true)) else emptyList(),
        modifier = modifier,
    )
}

@Composable
fun LimeFilterChip(
    selected: Boolean,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    @DrawableRes trailingIcon: Int? = null,
) {
    val colors = MaterialTheme.colorScheme
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        modifier = modifier,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon?.let { { Icon(painterResource(it), contentDescription = null, Modifier.size(18.dp)) } },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = colors.secondaryContainer,
            selectedLabelColor = colors.onSecondaryContainer,
        ),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(
    filters: List<Filter>,
    values: Map<String, FilterValue>,
    onChange: (FilterValue) -> Unit,
    onClear: (String) -> Unit,
    onReset: () -> Unit,
    onApply: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.source_filters),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            AccentTextButton(stringResource(R.string.source_reset), onReset)
        }
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            filters.forEach { filter ->
                val value = values[filter.id] ?: filter.defaultValue()
                FilterControl(filter, value, onChange, onClear)
            }
        }
        Button(onClick = onApply, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
            Text(stringResource(R.string.source_apply))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FilterControl(filter: Filter, value: FilterValue?, onChange: (FilterValue) -> Unit, onClear: (String) -> Unit) {
    val title = filter.title
    @Composable
    fun Header() {
        if (!title.isNullOrBlank()) Text(title, style = MaterialTheme.typography.titleSmall, color = ComiclyTheme.colors.accentText)
    }
    when (val k = filter.kind) {
        is FilterKind.Note -> Text(k.content, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        is FilterKind.Text -> OutlinedTextField(
            value = (value as? FilterValue.Text)?.value.orEmpty(),
            onValueChange = { if (it.isEmpty()) onClear(filter.id) else onChange(FilterValue.Text(filter.id, it)) },
            label = { Text(title ?: k.placeholder.orEmpty()) },
            placeholder = k.placeholder?.let { { Text(it) } },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        is FilterKind.Sort -> Column {
            Header()
            val sort = value as? FilterValue.Sort
            k.options.forEachIndexed { i, option ->
                val selected = sort?.index == i
                val ascending = sort?.ascending ?: k.defaultAscending
                Row(
                    Modifier
                        .fillMaxWidth()
                        .selectable(selected = selected, role = Role.RadioButton) {
                            val asc = if (selected && k.canAscend) !ascending else ascending
                            onChange(FilterValue.Sort(filter.id, i, asc))
                        }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(option, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    if (selected) {
                        Icon(
                            painterResource(if (ascending) R.drawable.ic_arrow_upward else R.drawable.ic_arrow_downward),
                            contentDescription = stringResource(if (ascending) R.string.source_ascending else R.string.source_descending),
                            tint = ComiclyTheme.colors.accentText,
                        )
                    }
                }
            }
        }
        is FilterKind.Check -> {
            val v = (value as? FilterValue.Check)?.value
            val state = when (v) {
                1 -> ToggleableState.On
                0 -> if (k.canExclude) ToggleableState.Indeterminate else ToggleableState.Off
                else -> ToggleableState.Off
            }
            val next: () -> Unit = {
                when {
                    v == null -> onChange(FilterValue.Check(filter.id, 1))
                    v == 1 && k.canExclude -> onChange(FilterValue.Check(filter.id, 0))
                    else -> onClear(filter.id)
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Checkbox, onClick = next),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TriStateCheckbox(state = state, onClick = null)
                Spacer(Modifier.size(8.dp))
                Text(k.name ?: title.orEmpty(), style = MaterialTheme.typography.bodyLarge)
            }
        }
        is FilterKind.Select -> Column {
            Header()
            Spacer(Modifier.height(6.dp))
            val selected = (value as? FilterValue.Select)?.value
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                k.options.forEachIndexed { i, option ->
                    val id = optionValue(k.ids, k.options, i)
                    LimeFilterChip(selected = selected == id, label = option, onClick = { onChange(FilterValue.Select(filter.id, id)) })
                }
            }
        }
        is FilterKind.MultiSelect -> Column {
            Header()
            Spacer(Modifier.height(6.dp))
            val ms = value as? FilterValue.MultiSelect
            val included = ms?.included.orEmpty()
            val excluded = ms?.excluded.orEmpty()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                k.options.forEachIndexed { i, option ->
                    val id = optionValue(k.ids, k.options, i)
                    val isIn = id in included
                    val isOut = id in excluded
                    LimeFilterChip(
                        selected = isIn || isOut,
                        label = option,
                        leadingIcon = when {
                            isIn -> { { Icon(painterResource(R.drawable.ic_check), contentDescription = stringResource(R.string.source_included), Modifier.size(18.dp)) } }
                            isOut -> { { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.source_excluded), Modifier.size(18.dp)) } }
                            else -> null
                        },
                        onClick = {
                            // none → include → (exclude) → none
                            val (inc, exc) = when {
                                isIn && k.canExclude -> (included - id) to (excluded + id)
                                isIn -> (included - id) to excluded
                                isOut -> included to (excluded - id)
                                else -> (included + id) to excluded
                            }
                            if (inc.isEmpty() && exc.isEmpty()) onClear(filter.id) else onChange(FilterValue.MultiSelect(filter.id, inc, exc))
                        },
                    )
                }
            }
        }
        is FilterKind.Range -> Column {
            Header()
            val r = value as? FilterValue.Range
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RangeField(stringResource(R.string.source_from), r?.from, Modifier.weight(1f)) { onChange(FilterValue.Range(filter.id, it, r?.to)) }
                RangeField(stringResource(R.string.source_to), r?.to, Modifier.weight(1f)) { onChange(FilterValue.Range(filter.id, r?.from, it)) }
            }
        }
    }
}

@Composable
private fun RangeField(label: String, value: Float?, modifier: Modifier, onChange: (Float?) -> Unit) {
    var text by remember(value) { mutableStateOf(value?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }.orEmpty()) }
    OutlinedTextField(
        value = text,
        onValueChange = {
            text = it
            onChange(it.toFloatOrNull())
        },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}
