package app.comicly.ui.history

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.HistoryEntry
import app.comicly.data.CoreGateway
import app.comicly.data.userMessageRes
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HistoryUiState(
    val loading: Boolean = true,
    /** Newest first. */
    val entries: List<HistoryEntry> = emptyList(),
    val incognito: Boolean = false,
    @StringRes val message: Int? = null,
)

/** [entries] (newest first) by the day they were read, keeping the order. */
fun groupByDay(entries: List<HistoryEntry>, zone: ZoneId): List<Pair<LocalDate, List<HistoryEntry>>> =
    entries.groupBy { Instant.ofEpochSecond(it.lastReadAt).atZone(zone).toLocalDate() }
        .toList()
        .sortedByDescending { it.first }

/** H1: titles opened, newest first; remove one or clear all. Incognito records nothing (core). */
class HistoryViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.HistoryChanged || it == CoreEvent.SettingsChanged) reload() }
        }
        viewModelScope.launch { reload() }
    }

    fun remove(entryId: Long) = work { core.removeHistory(entryId) }
    fun clear() = work { core.clearHistory() }
    fun messageShown() = _state.update { it.copy(message = null) }

    private fun work(block: suspend () -> Unit) {
        viewModelScope.launch {
            runCatching { block() }.onFailure { e -> _state.update { it.copy(message = e.userMessageRes()) } }
            reload()
        }
    }

    private suspend fun reload() {
        val entries = runCatching { core.history(LIMIT, 0) }.getOrDefault(emptyList())
        val incognito = runCatching { core.settings().incognito }.getOrDefault(false)
        _state.update { it.copy(loading = false, entries = entries, incognito = incognito) }
    }

    companion object {
        const val LIMIT = 500
    }
}
