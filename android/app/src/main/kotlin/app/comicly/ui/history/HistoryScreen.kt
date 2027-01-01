package app.comicly.ui.history

import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.HistoryEntry
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.OnTabReselected
import app.comicly.ui.ReaderRequest
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.CoreMessages
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.LanguageLine
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.nav.TabNavigator
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date

/** H1 History, grouped by day. */
@Composable
fun HistoryScreen(navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val vm: HistoryViewModel = viewModel { HistoryViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    val listState = rememberLazyListState()
    OnTabReselected(Destination.History) { listState.animateScrollToItem(0) }
    val app = LocalAppNavigator.current
    var confirmClear by remember { mutableStateOf(false) }
    val context = LocalContext.current

    TopLevelScaffold(
        title = stringResource(R.string.nav_history),
        actions = {
            if (state.entries.isNotEmpty()) {
                IconButton(onClick = { confirmClear = true }) {
                    Icon(painterResource(R.drawable.ic_delete), contentDescription = stringResource(R.string.history_clear))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (state.incognito) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_visibility_off), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
                    Text(stringResource(R.string.history_incognito), color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (!state.loading && state.entries.isEmpty()) {
                Box(Modifier.fillMaxSize()) {
                    EmptyState(icon = R.drawable.ic_history, title = stringResource(R.string.history_empty_title), text = stringResource(R.string.history_empty_text))
                }
            } else {
                val groups = remember(state.entries) { groupByDay(state.entries, ZoneId.systemDefault()) }
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                    groups.forEach { (day, entries) ->
                        item(key = "day-$day") { DayHeader(day) }
                        itemsIndexed(entries, key = { _, entry -> entry.id }) { index, entry ->
                            HistoryRow(
                                entry = entry,
                                time = DateFormat.getTimeFormat(context).format(Date(entry.lastReadAt * 1000)),
                                shape = groupShape(index == 0, index == entries.lastIndex),
                                onOpen = { app.openReader(ReaderRequest(entry.sourceId, entry.key)) },
                                onTitle = { navigator.openTitle(entry.sourceId, entry.key) },
                                onRemove = { vm.remove(entry.id) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.history_clear_title)) },
            text = { Text(stringResource(R.string.history_clear_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    vm.clear()
                }) { Text(stringResource(R.string.history_clear), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { AccentTextButton(stringResource(R.string.cancel), { confirmClear = false }) },
        )
    }
}

@Composable
private fun DayHeader(day: LocalDate) {
    val today = LocalDate.now()
    val label = when (day) {
        today -> stringResource(R.string.history_today)
        today.minusDays(1) -> stringResource(R.string.history_yesterday)
        else -> DateUtils.formatDateTime(
            LocalContext.current,
            day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli(),
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY,
        )
    }
    Text(
        label,
        style = MaterialTheme.typography.titleSmall,
        color = app.comicly.ui.theme.ComiclyTheme.colors.accentText,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** A day's rows form one card: round at its ends, 2 dp apart. */
private fun groupShape(first: Boolean, last: Boolean): RoundedCornerShape {
    val top = if (first) 20.dp else 4.dp
    val bottom = if (last) 20.dp else 4.dp
    return RoundedCornerShape(top, top, bottom, bottom)
}

/** Tapping reads on where the title was left; the menu has the rest. */
@Composable
private fun HistoryRow(
    entry: HistoryEntry,
    time: String,
    shape: RoundedCornerShape,
    onOpen: () -> Unit,
    onTitle: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val resume = stringResource(R.string.resume_cd, entry.title)
    Row(
        Modifier
            .padding(start = 16.dp, end = 16.dp, bottom = 2.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceContainer)
            .clickable(onClickLabel = resume, onClick = onOpen)
            .padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(entry.sourceId, entry.coverUrl, Modifier.width(46.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LanguageLine(entry.sourceId, entry.key) {
                Text(
                    "${entry.chapterLabel?.let { CoreMessages.chapter(LocalResources.current, it) } ?: stringResource(R.string.history_opened)} · $time",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
        }
        var menu by remember { mutableStateOf(false) }
        Box {
            IconButton(onClick = { menu = true }, modifier = Modifier.testTag("history_menu_${entry.key}")) {
                Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.history_more_cd, entry.title))
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_go_to_title)) },
                    onClick = {
                        menu = false
                        onTitle()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_remove)) },
                    onClick = {
                        menu = false
                        onRemove()
                    },
                )
            }
        }
    }
}
