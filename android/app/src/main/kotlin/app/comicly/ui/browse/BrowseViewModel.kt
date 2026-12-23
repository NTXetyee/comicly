package app.comicly.ui.browse

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.SourceContentRating
import app.comicly.core.SourceInfo
import app.comicly.core.SourceList
import app.comicly.data.CoreGateway
import app.comicly.data.userMessageRes
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A picked source file: its name (for messages) and how to read it. */
class SourceFile(val name: String, val read: suspend () -> ByteArray)

/** What installing picked files did. */
data class InstallSummary(
    val installed: Int,
    /** Same version again: a reinstall, not a new source. */
    val reinstalled: Int,
    val failures: List<Pair<String, UiText>>,
) {
    fun text(resources: Resources): String {
        fun count(id: Int, n: Int) = resources.getQuantityString(id, n, n)
        val parts = listOfNotNull(
            if (installed > 0) count(R.plurals.install_installed, installed) else null,
            if (reinstalled > 0) count(R.plurals.install_reinstalled, reinstalled) else null,
            if (failures.isNotEmpty()) count(R.plurals.install_failed, failures.size) else null,
        )
        val details = failures.map { (file, error) -> resources.getString(R.string.install_failed_file, file, error.resolve(resources)) }
        return (listOf(parts.joinToString(", ") + ".") + details).joinToString("\n")
    }
}

/** What happened on the last "refresh lists". */
data class ListsRefreshed(val lists: Int, val failed: Int)

data class BrowseUiState(
    val loading: Boolean = true,
    val lists: List<SourceList> = emptyList(),
    /** Preferred first, then the user's order (from the core). */
    val installed: List<SourceInfo> = emptyList(),
    /** Not installed yet, from every list. */
    val available: List<SourceInfo> = emptyList(),
    /** [available] after the find box, the language and the 18+ filter. */
    val shownAvailable: List<SourceInfo> = emptyList(),
    val query: String = "",
    /** Null = all languages. */
    val language: String? = null,
    val showNsfw: Boolean = true,
    /** Source ids or list URLs with a call in flight. */
    val busy: Set<String> = emptySet(),
    val refreshing: Boolean = false,
    val refreshed: ListsRefreshed? = null,
    val message: UiText? = null,
    /** Error from the last "add list" attempt, shown under the URL field. */
    @StringRes val addListError: Int? = null,
    val installSummary: InstallSummary? = null,
) {
    val languages: List<String>
        get() = available.flatMapTo(HashSet()) { it.languages + it.lang }.filter { it != "multi" && it.isNotEmpty() }.sorted()

    /** The list's name, only when several lists are added (same-named sources). */
    fun listName(source: SourceInfo): String? = if (lists.size < 2) null else lists.firstOrNull { it.url == source.listUrl }?.name

    fun filtered(): BrowseUiState {
        val wanted = query.trim()
        return copy(
            shownAvailable = available.filter {
                (wanted.isEmpty() || it.name.lowercase(Locale.ROOT).contains(wanted.lowercase(Locale.ROOT))) &&
                    (language == null || it.lang == language || language in it.languages) &&
                    (showNsfw || it.contentRating == SourceContentRating.SAFE)
            },
        )
    }
}

/** Browse (B1), Settings › Source Lists (T9) and onboarding O4 share this. */
class BrowseViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(BrowseUiState())
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private val reloads = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch { for (request in reloads) reload() }
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.SourcesChanged) reloads.trySend(Unit) }
        }
        viewModelScope.launch {
            reload()
            // Lists added but never fetched (e.g. after a restore) get fetched once.
            if (core.autoRefreshLists && _state.value.lists.any { it.lastRefreshed == null && it.error == null }) refresh()
        }
    }

    fun setQuery(query: String) = _state.update { it.copy(query = query).filtered() }
    fun setLanguage(language: String?) = _state.update { it.copy(language = language).filtered() }
    fun setShowNsfw(show: Boolean) = _state.update { it.copy(showNsfw = show).filtered() }

    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true, refreshed = null) }
        viewModelScope.launch {
            try {
                val lists = core.refreshSourceLists()
                _state.update { it.copy(refreshed = ListsRefreshed(lists.size, lists.count { list -> list.error != null })) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e.uiText()) }
            }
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
        if (trimmed.isEmpty()) {
            _state.update { it.copy(addListError = R.string.lists_paste_first) }
            return
        }
        if (trimmed in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + trimmed, addListError = null, refreshed = null) }
        viewModelScope.launch {
            try {
                core.addSourceList(trimmed)
                onAdded()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(addListError = e.userMessageRes()) }
            }
            reload()
            _state.update { it.copy(busy = it.busy - trimmed) }
        }
    }

    /**
     * Installs picked source files one after another (owner decision 21: Comicly links to no
     * sources) and reports one summary. A file that can't be read doesn't stop the others.
     */
    fun installPackages(files: List<SourceFile>) {
        if (files.isEmpty() || "package" in _state.value.busy) return
        _state.update { it.copy(busy = it.busy + "package", installSummary = null) }
        viewModelScope.launch {
            var installed = 0
            var reinstalled = 0
            val failures = ArrayList<Pair<String, UiText>>()
            val before = try {
                core.installedSources().associate { it.id to it.version }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            for (file in files) {
                try {
                    val info = core.installSourcePackage(file.read())
                    if (before[info.id] == info.version) reinstalled++ else installed++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures += file.name to e.uiText()
                }
            }
            reload()
            _state.update { it.copy(busy = it.busy - "package", installSummary = InstallSummary(installed, reinstalled, failures)) }
        }
    }

    fun dismissInstallSummary() = _state.update { it.copy(installSummary = null) }
    fun clearAddListError() = _state.update { it.copy(addListError = null) }
    fun messageShown() = _state.update { it.copy(message = null) }

    private fun work(id: String, block: suspend () -> Unit) {
        if (id in _state.value.busy) return
        // The file summary and "Updated N lists" were about an earlier action.
        _state.update { it.copy(busy = it.busy + id, installSummary = null, refreshed = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(message = e.uiText()) }
            }
            reload()
            _state.update { it.copy(busy = it.busy - id) }
        }
    }

    private suspend fun reload() {
        try {
            val (lists, installed, available) = core.call { Triple(sourceLists(), installedSources(), availableSources()) }
            _state.update {
                val next = it.copy(
                    loading = false,
                    lists = lists,
                    installed = installed,
                    available = available.filterNot { s -> s.installed },
                )
                // A language nothing offers any more would hide everything.
                next.copy(language = next.language?.takeIf { code -> code in next.languages }).filtered()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, message = e.uiText()) }
        }
    }
}
