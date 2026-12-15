package app.comicly.ui.browse

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.SourceInfo
import app.comicly.core.SourceList
import app.comicly.data.CoreGateway
import app.comicly.data.userMessageRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BrowseUiState(
    val loading: Boolean = true,
    val lists: List<SourceList> = emptyList(),
    /** Preferred first, then the user's order (from the core). */
    val installed: List<SourceInfo> = emptyList(),
    /** Not installed yet, from every list. */
    val available: List<SourceInfo> = emptyList(),
    /** Source ids or list URLs with a call in flight. */
    val busy: Set<String> = emptySet(),
    val refreshing: Boolean = false,
    @StringRes val message: Int? = null,
    /** Error from the last "add list" attempt, shown under the URL field. */
    @StringRes val addListError: Int? = null,
)

/** Browse (B1), Settings › Source Lists (T9) and onboarding O4 share this. */
class BrowseViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(BrowseUiState())
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.SOURCES_CHANGED) reload() }
        }
        viewModelScope.launch {
            reload()
            // Lists added but never fetched (e.g. after a restore) get fetched once.
            if (core.autoRefreshLists && _state.value.lists.any { it.lastRefreshed == null && it.error == null }) refresh()
        }
    }

    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            runCatching { core.refreshSourceLists() }.onFailure { e -> _state.update { it.copy(message = e.userMessageRes()) } }
            reload()
            _state.update { it.copy(refreshing = false) }
        }
    }

    fun install(id: String) = work(id) { core.installSource(id) }
    fun update(id: String) = work(id) { core.updateSource(id) }
    fun uninstall(id: String) = work(id) { core.uninstallSource(id) }
    fun setPreferred(id: String?) = work(id ?: "") { core.setPreferredSource(id) }
    fun removeList(url: String) = work(url) { core.removeSourceList(url) }

    /** Adds a list by URL; [onAdded] runs when it worked (to clear the field). */
    fun addList(url: String, onAdded: () -> Unit = {}) {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return
        _state.update { it.copy(busy = it.busy + trimmed, addListError = null) }
        viewModelScope.launch {
            runCatching { core.addSourceList(trimmed) }
                .onSuccess { onAdded() }
                .onFailure { e -> _state.update { it.copy(addListError = e.userMessageRes()) } }
            _state.update { it.copy(busy = it.busy - trimmed) }
            reload()
        }
    }

    /** Installs a source file the user picked (owner decision 21: Comicly links to no sources). */
    fun installPackage(read: suspend () -> ByteArray) = work("package") { core.installSourcePackage(read()) }

    fun clearAddListError() = _state.update { it.copy(addListError = null) }
    fun messageShown() = _state.update { it.copy(message = null) }

    private fun work(id: String, block: suspend () -> Unit) {
        if (id in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + id) }
        viewModelScope.launch {
            runCatching { block() }.onFailure { e -> _state.update { it.copy(message = e.userMessageRes()) } }
            _state.update { it.copy(busy = it.busy - id) }
            reload()
        }
    }

    private suspend fun reload() {
        runCatching {
            Triple(core.sourceLists(), core.installedSources(), core.availableSources())
        }.onSuccess { (lists, installed, available) ->
            _state.update {
                it.copy(
                    loading = false,
                    lists = lists,
                    installed = installed,
                    available = available.filterNot { s -> s.installed },
                )
            }
        }.onFailure { e -> _state.update { it.copy(loading = false, message = e.userMessageRes()) } }
    }
}
