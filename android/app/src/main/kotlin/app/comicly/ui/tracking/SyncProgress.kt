package app.comicly.ui.tracking

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.Tracker
import app.comicly.core.TrackerOverview
import app.comicly.tracking.Tracking
import app.comicly.ui.common.UiText
import app.comicly.ui.common.displayName
import app.comicly.ui.common.text
import app.comicly.ui.theme.ComiclyTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncProgressState(
    val pulling: Boolean = false,
    val overview: TrackerOverview? = null,
    /** Sources are being searched for the titles. */
    val matching: Boolean = false,
    /** The list couldn't be read. */
    val failed: Boolean = false,
    val error: UiText? = null,
) {
    val pulled: Boolean get() = !pulling && !failed && overview?.pulled == true

    /** Pulled, and nothing is left to search. */
    val finished: Boolean get() = pulled && !matching && overview?.waiting == 0u
}

/** O5: the list is pulled, tracker folders are filled, titles are matched to sources. */
class SyncProgressViewModel(private val tracking: Tracking, private val tracker: Tracker, pull: Boolean) : ViewModel() {
    private val _state = MutableStateFlow(SyncProgressState(pulling = pull))
    val state: StateFlow<SyncProgressState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            tracking.core.events
                .filter { it == CoreEvent.TrackersChanged || it is CoreEvent.TrackerMatching }
                .collect { refresh() }
        }
        viewModelScope.launch {
            tracking.sync.state
                .map { s -> s.matching?.let { it.done < it.total } == true }
                .distinctUntilChanged()
                .collect { matching -> _state.update { it.copy(matching = matching) } }
        }
        viewModelScope.launch {
            if (pull) {
                tracking.sync.sync(force = true)
                refresh()
                val sync = tracking.sync.state.value
                val failed = sync.error != null || _state.value.overview?.pulled != true
                _state.update { it.copy(pulling = false, failed = failed, error = sync.error) }
            } else {
                refresh()
            }
        }
    }

    private suspend fun refresh() {
        val overview = runCatching { tracking.calls.overview(tracker) }.getOrNull() ?: return
        _state.update { it.copy(overview = overview) }
    }
}

/** The first sync over the settings. Closing it leaves the work running. */
@Composable
fun SyncProgressSheet(showing: Int, tracker: Tracker, pull: Boolean, onClose: () -> Unit) {
    val tracking = tracking()
    val vm: SyncProgressViewModel = viewModel(key = "sync-progress-$showing-$tracker") { SyncProgressViewModel(tracking, tracker, pull) }
    val state by vm.state.collectAsStateWithLifecycle()
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.progress_title, tracker.displayName),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() },
            )
            SyncProgressPanel(state, tracker)
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().testTag("progress_close")) {
                Text(stringResource(if (state.finished) R.string.progress_done else R.string.progress_background))
            }
        }
    }
}

/** The body of the sheet and of onboarding's last step. */
@Composable
fun SyncProgressPanel(state: SyncProgressState, tracker: Tracker, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val overview = state.overview
    val total = overview?.total?.toInt() ?: 0
    val waiting = overview?.waiting?.toInt() ?: 0
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.progress_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
        )
        Line(
            label = stringResource(R.string.progress_pulled),
            value = when {
                state.pulling -> stringResource(R.string.progress_pulling)
                state.pulled -> pluralStringResource(R.plurals.progress_titles, total, total)
                else -> ""
            },
            done = state.pulled,
            busy = state.pulling,
        )
        Line(
            label = stringResource(R.string.progress_folders),
            value = if (state.pulled) overview?.folders?.toString().orEmpty() else "",
            done = state.pulled,
        )
        Line(
            label = stringResource(R.string.progress_matching),
            value = if (total > 0) stringResource(R.string.progress_matching_count, total - waiting, total) else "",
            done = state.finished,
        )
        LinearProgressIndicator(
            progress = { if (total > 0) (total - waiting).toFloat() / total else 0f },
            modifier = Modifier.fillMaxWidth(),
            color = ComiclyTheme.colors.accentText,
            drawStopIndicator = {},
        )
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Count(overview?.linked?.toInt() ?: 0, R.string.progress_linked, ComiclyTheme.colors.accentText, Modifier.weight(1f))
            Count(overview?.needALook?.toInt() ?: 0, R.string.progress_need_a_look, ComiclyTheme.colors.warning, Modifier.weight(1f))
            Count(waiting, R.string.progress_waiting, colors.onSurface, Modifier.weight(1f))
        }
        val status = when {
            state.failed -> state.error?.text() ?: stringResource(R.string.progress_failed, tracker.displayName)
            state.pulling -> stringResource(R.string.progress_reading, tracker.displayName)
            state.matching -> stringResource(R.string.progress_searching)
            waiting > 0 -> pluralStringResource(R.plurals.progress_left, waiting, waiting)
            state.finished -> stringResource(R.string.progress_all_done)
            else -> null
        }
        if (status != null) {
            Text(
                status,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.failed) colors.error else colors.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        Text(stringResource(R.string.progress_note), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

@Composable
private fun Line(label: String, value: String, done: Boolean, busy: Boolean = false) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .heightIn(min = 48.dp)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.titleSmall)
        when {
            busy -> CircularProgressIndicator(Modifier.size(20.dp), color = ComiclyTheme.colors.accentText, strokeWidth = 2.dp)
            done -> Icon(
                painterResource(R.drawable.ic_check_circle),
                contentDescription = stringResource(R.string.progress_done_cd),
                tint = ComiclyTheme.colors.accentText,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun Count(count: Int, label: Int, color: Color, modifier: Modifier) {
    Column(
        modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .semantics(mergeDescendants = true) {}
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(count.toString(), style = MaterialTheme.typography.titleLarge, color = color)
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
    }
}
