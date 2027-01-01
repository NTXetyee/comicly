package app.comicly.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.Core
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.DownloadItem
import app.comicly.core.Folder
import app.comicly.core.FolderKind
import app.comicly.core.HistoryEntry
import app.comicly.core.LibraryItem
import app.comicly.data.CoreGateway
import app.comicly.files.OWN_FILES
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One entry of the folder tab row. `id == null` is "All". */
data class FolderTab(
    val id: Long?,
    val name: String,
    val count: Int,
    /** One of the user's own, not the tracker's. */
    val custom: Boolean = false,
    /** Which of the tracker's folders it is. */
    val statusKey: String? = null,
)

/** Which selection actions have something to do (never a button that does nothing). */
data class SelectionActions(
    val markRead: Boolean = false,
    val markUnread: Boolean = false,
    val download: Boolean = false,
    val downloadUpscaled: Boolean = false,
)

/** A folder in the selection's folder sheet: ticked for all, none or only some selected titles. */
enum class Membership { ALL, NONE, SOME }

data class FolderChoice(val folder: Folder, val initial: Membership, val chosen: Membership = initial)

/** What a bulk action did: [done] for the titles that worked, and how many failed and why. */
data class BulkResult(val done: UiText?, val failed: Int = 0, val error: UiText? = null)

/** What one folder shows. */
data class FolderPage(
    /** Titles, sorted and filtered by [options]. */
    val items: List<LibraryItem>,
    /** The folder itself has no titles. */
    val empty: Boolean,
    val options: LibraryViewOptions,
    /** The title to resume is here: elsewhere the button would be for something not on the page. */
    val hasResume: Boolean = false,
) {
    /** The folder has titles, but none pass the filters. */
    val nothingMatches: Boolean get() = !empty && items.isEmpty()
}

data class LibraryUiState(
    val folders: List<FolderTab> = listOf(FolderTab(null, "", 0)),
    val selectedFolderId: Long? = null,
    /** By folder id: the neighbours too, so a swipe shows them right away. */
    val pages: Map<Long?, FolderPage> = emptyMap(),
    val loading: Boolean = true,
    /** Nothing in the library at all (not just this folder). */
    val libraryEmpty: Boolean = true,
    val options: LibraryViewOptions = LibraryViewOptions(),
    val settings: AppSettings? = null,
    val signedIn: Boolean = false,
    val sourceNames: Map<String, String> = emptyMap(),
    /** Most recently read title, for the Resume button. */
    val resume: HistoryEntry? = null,
    val selected: Set<Long> = emptySet(),
    val actions: SelectionActions = SelectionActions(),
    /** A bulk action is running. */
    val working: Boolean = false,
    val folderChoices: List<FolderChoice>? = null,
    val result: BulkResult? = null,
) {
    val selectedIndex: Int get() = folders.indexOfFirst { it.id == selectedFolderId }.coerceAtLeast(0)
    val selectedFolder: FolderTab get() = folders[selectedIndex]
    val selecting: Boolean get() = selected.isNotEmpty()

    /** The selected folder's; null until it is loaded. */
    val page: FolderPage? get() = pages[selectedFolderId]
    val items: List<LibraryItem> get() = page?.items.orEmpty()
    val nothingMatches: Boolean get() = page?.nothingMatches == true
    val showResume: Boolean get() = settings?.resumeButton == true && resume?.chapterKey != null && page?.hasResume == true
}

class LibraryViewModel(
    private val core: CoreGateway,
    private val prefs: LibraryPrefs = LibraryPrefs.InMemory(),
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryUiState(options = prefs.options))
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    // Conflated: a burst of events (a bulk action, a download) reloads once more, not once each.
    private val reloads = Channel<Unit>(Channel.CONFLATED)
    private val actionChecks = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch { for (request in reloads) reload() }
        viewModelScope.launch { for (request in actionChecks) checkActions() }
        viewModelScope.launch {
            core.events.collect { event ->
                when (event) {
                    CoreEvent.FoldersChanged, CoreEvent.LibraryChanged, CoreEvent.SettingsChanged, CoreEvent.HistoryChanged,
                    CoreEvent.DownloadsChanged, CoreEvent.SourcesChanged, CoreEvent.TrackersChanged,
                    is CoreEvent.ChapterDownloaded,
                    -> reloads.trySend(Unit)
                    else -> Unit
                }
            }
        }
        reloads.trySend(Unit)
    }

    fun selectFolder(id: Long?) {
        if (id == _state.value.selectedFolderId) return
        _state.update { it.copy(selectedFolderId = id, selected = emptySet()) }
        if (_state.value.page == null) reloads.trySend(Unit)
    }

    fun setOptions(options: LibraryViewOptions) {
        prefs.options = options
        _state.update { it.copy(options = options) }
        reloads.trySend(Unit)
    }

    fun clearFilters() = setOptions(_state.value.options.copy(onlyUnread = false, onlyDownloaded = false))

    /** Grid (L1) or list (L2), saved in the core. */
    fun setListLayout(list: Boolean) {
        val settings = _state.value.settings ?: return
        _state.update { it.copy(settings = settings.copy(libraryListView = list)) }
        viewModelScope.launch {
            try {
                core.setSettings(core.settings().copy(libraryListView = list))
            } catch (e: CoreException) {
                _state.update { it.copy(result = BulkResult(null, 1, e.uiText())) }
            }
        }
    }

    // Selection (L5) -----------------------------------------------------------------------------

    fun toggle(titleId: Long) = select { if (titleId in it) it - titleId else it + titleId }
    fun selectAll() = select { _state.value.items.mapTo(HashSet()) { it.titleId } }
    fun endSelection() = select { emptySet() }

    private fun select(change: (Set<Long>) -> Set<Long>) {
        if (_state.value.working) return
        _state.update {
            val selected = change(it.selected)
            it.copy(selected = selected, actions = if (selected.isEmpty()) SelectionActions() else it.actions)
        }
        actionChecks.trySend(Unit)
    }

    private fun selectedItems(): List<LibraryItem> = _state.value.selected.let { ids -> _state.value.items.filter { it.titleId in ids } }

    private suspend fun checkActions() {
        val items = selectedItems()
        if (items.isEmpty()) return
        val actions = runCatching {
            core.call {
                var markRead = false
                var markUnread = false
                var download = false
                var upscale = false
                val queue by lazy { downloads() }
                val queued by lazy { queue.groupBy({ it.sourceId to it.mangaKey }, { it.chapter.key }) }
                for (item in items) {
                    markRead = markRead || item.unreadCount > 0u
                    if (markUnread && (item.unreadCount == 0u || (download && upscale))) continue
                    val read = chapterProgress(item.sourceId, item.key).filter { it.read }.mapTo(HashSet()) { it.chapterKey }
                    markUnread = markUnread || read.isNotEmpty()
                    // Without a source there is nothing to download from.
                    if ((!download || !upscale) && item.unreadCount > 0u && !item.needsSource && item.sourceId != OWN_FILES) {
                        val chapters = storedChapters(item.sourceId, item.key)
                        val have = downloadedChapters(item.sourceId, item.key).toHashSet()
                        have += queued[item.sourceId to item.key].orEmpty()
                        download = download || chapters.isEmpty() || chapters.any { it.key !in read && it.key !in have && !it.locked }
                        val done = upscaledKeys(item, queue)
                        upscale = upscale || chapters.isEmpty() || chapters.any { it.key !in read && it.key !in done && !it.locked }
                    }
                    if (markRead && markUnread && download && upscale) break
                }
                SelectionActions(markRead, markUnread, download, upscale)
            }
        }.getOrElse { SelectionActions() }
        _state.update { if (it.selected.isEmpty()) it else it.copy(actions = actions) }
    }

    // Bulk actions -------------------------------------------------------------------------------

    fun markRead() = bulk(R.plurals.result_marked_read, R.plurals.result_chapters_read) { item -> mark(item, read = true) }

    fun markUnread() = bulk(R.plurals.result_marked_unread, R.plurals.result_chapters_unread) { item -> mark(item, read = false) }

    /** Returns how many chapters changed. */
    private suspend fun mark(item: LibraryItem, read: Boolean): Int = core.call {
        val readKeys = chapterProgress(item.sourceId, item.key).filter { it.read }.mapTo(HashSet()) { it.chapterKey }
        val keys = if (read) {
            storedChapters(item.sourceId, item.key).map { it.key }.filter { it !in readKeys }
        } else {
            readKeys.toList()
        }
        if (keys.isNotEmpty()) markRead(item.sourceId, item.key, keys, read)
        keys.size
    }

    /** Chapters saved upscaled, or on their way to it. */
    private fun Core.upscaledKeys(item: LibraryItem, queue: List<DownloadItem>): Set<String> =
        upscaledChapters(item.sourceId, item.key).mapTo(HashSet()) { it.chapterKey }.apply {
            queue.filter { it.sourceId == item.sourceId && it.mangaKey == item.key && it.upscale > 0u }.forEach { add(it.chapter.key) }
        }

    /** L4: queues each title's unread chapters, oldest first. */
    fun downloadUnread() = queueUnread(upscaled = false)

    /** The same, upscaled after downloading; downloaded ones are only upscaled. */
    fun downloadUnreadUpscaled() = queueUnread(upscaled = true)

    private fun queueUnread(upscaled: Boolean) {
        // A source whose check the user closed isn't asked again for every other title of it.
        val refused = HashMap<String, CoreException>()
        val none = if (upscaled) R.string.upscale_nothing_to_download else R.string.result_nothing_to_download
        bulk(titles = null, chapters = R.plurals.result_queued, none = none) { item ->
            if (item.needsSource || item.sourceId == OWN_FILES) return@bulk 0
            refused[item.sourceId]?.let { throw it }
            val result = try {
                core.mangaWithChapters(item.sourceId, item.key)
            } catch (e: CoreException.Challenge) {
                refused[item.sourceId] = e
                throw e
            }
            core.call {
                val read = chapterProgress(item.sourceId, item.key).filter { it.read }.mapTo(HashSet()) { it.chapterKey }
                val have = if (upscaled) {
                    upscaledKeys(item, downloads())
                } else {
                    downloadedChapters(item.sourceId, item.key).toHashSet().apply {
                        downloads().filter { it.sourceId == item.sourceId && it.mangaKey == item.key }.forEach { add(it.chapter.key) }
                    }
                }
                val wanted = result.chapters.asReversed().filter { it.key !in read && it.key !in have && !it.locked }
                if (wanted.isNotEmpty()) {
                    if (upscaled) {
                        enqueueUpscaledDownloads(item.sourceId, item.key, wanted)
                    } else {
                        enqueueDownloads(item.sourceId, item.key, wanted)
                    }
                }
                wanted.size
            }
        }
    }

    fun remove() = bulk(R.plurals.result_removed, chapters = null) { item ->
        core.removeFromLibrary(item.titleId)
        1
    }

    fun openFolders() {
        val items = selectedItems()
        if (items.isEmpty()) return
        viewModelScope.launch {
            try {
                val choices = core.call {
                    val memberships = items.map { titleFolders(it.titleId).toSet() }
                    folders().map { folder ->
                        val count = memberships.count { folder.id in it }
                        FolderChoice(folder, if (count == 0) Membership.NONE else if (count == memberships.size) Membership.ALL else Membership.SOME)
                    }
                }
                _state.update { it.copy(folderChoices = choices) }
            } catch (e: CoreException) {
                _state.update { it.copy(result = BulkResult(null, 1, e.uiText())) }
            }
        }
    }

    /** Ticks or unticks a folder; one that only some titles are in can be left as it is. */
    fun toggleFolder(folderId: Long) = _state.update { state ->
        val choices = state.folderChoices ?: return@update state
        val target = choices.first { it.folder.id == folderId }
        val next = when (target.chosen) {
            Membership.SOME -> Membership.ALL
            Membership.ALL -> Membership.NONE
            Membership.NONE -> if (target.initial == Membership.SOME) Membership.SOME else Membership.ALL
        }
        val tracker = target.folder.kind == FolderKind.TRACKER_STATUS
        state.copy(
            folderChoices = choices.map {
                when {
                    it.folder.id == folderId -> it.copy(chosen = next)
                    // A title is in one tracker folder at most.
                    tracker && next == Membership.ALL && it.folder.kind == FolderKind.TRACKER_STATUS -> it.copy(chosen = Membership.NONE)
                    else -> it
                }
            },
        )
    }

    /** A folder made in the sheet joins it, ticked for every selected title. */
    fun addFolder(folder: Folder) = _state.update { state ->
        val choices = state.folderChoices ?: return@update state
        state.copy(folderChoices = choices + FolderChoice(folder, Membership.NONE, Membership.ALL))
    }

    fun dismissFolders() = _state.update { it.copy(folderChoices = null) }

    fun applyFolders() {
        val choices = _state.value.folderChoices ?: return
        _state.update { it.copy(folderChoices = null) }
        val add = choices.filter { it.chosen == Membership.ALL }.map { it.folder.id }.toSet()
        val drop = choices.filter { it.chosen == Membership.NONE }.map { it.folder.id }.toSet()
        bulk(R.plurals.result_folders, chapters = null) { item ->
            core.call {
                val now = titleFolders(item.titleId).toSet()
                val next = now + add - drop
                if (next == now) 0 else 1.also { setTitleFolders(item.titleId, next.toList()) }
            }
        }
    }

    /**
     * Runs [action] on every selected title, off the main thread. It returns how much it changed
     * (0 = nothing to do). One message: what worked, and what failed without hiding it. It counts
     * titles ([titles]) or, when only one title changed or [titles] is null, chapters.
     */
    private fun bulk(titles: Int?, chapters: Int?, none: Int? = null, action: suspend (LibraryItem) -> Int) {
        val items = selectedItems()
        if (items.isEmpty() || _state.value.working) return
        _state.update { it.copy(working = true) }
        viewModelScope.launch {
            var changedTitles = 0
            var changed = 0
            var failed = 0
            var error: UiText? = null
            for (item in items) {
                try {
                    val n = action(item)
                    changed += n
                    if (n > 0) changedTitles++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failed++
                    if (error == null) error = e.uiText()
                }
            }
            val done = when {
                changed == 0 -> none?.takeIf { failed == 0 }?.let { UiText.res(it) }
                chapters != null && (titles == null || changedTitles == 1) -> UiText.plural(chapters, changed)
                else -> titles?.let { UiText.plural(it, changedTitles) }
            }
            _state.update {
                it.copy(
                    working = false,
                    selected = emptySet(),
                    actions = SelectionActions(),
                    result = if (done == null && failed == 0) null else BulkResult(done, failed, error),
                )
            }
            reloads.trySend(Unit)
        }
    }

    fun resultShown() = _state.update { it.copy(result = null) }

    private suspend fun reload() {
        try {
            val options = _state.value.options
            val loaded = core.call {
                val settings = settings()
                val folders = folders()
                val total = libraryCount().toInt()
                val tabs = buildList {
                    if (settings.showAllFolder || folders.isEmpty()) add(FolderTab(null, "", total))
                    folders.forEach { add(FolderTab(it.id, it.name, it.titleCount.toInt(), it.kind == FolderKind.CUSTOM, it.statusKey)) }
                }
                val history = runCatching { history(1000u, 0u) }.getOrDefault(emptyList())
                val rank = HashMap<Long, Int>()
                history.forEachIndexed { i, entry -> rank.putIfAbsent(entry.titleId, i) }
                val resume = history.firstOrNull { it.chapterKey != null } ?: history.firstOrNull()
                val signedIn = runCatching { trackerAccount(preferredTracker()) != null }.getOrDefault(false)
                val names = runCatching { installedSources().associate { it.id to it.name } }.getOrDefault(emptyMap())
                Loaded(tabs, rank, total, settings, signedIn, names, resume)
            }
            suspend fun page(folderId: Long?): FolderPage = core.call {
                val all = library(folderId)
                FolderPage(options.apply(all, loaded.rank), all.isEmpty(), options, loaded.resume?.let { r -> all.any { it.titleId == r.titleId } } == true)
            }
            // A deleted (or hidden) folder falls back to the first tab.
            fun shownOf(wanted: Long?) = if (loaded.tabs.any { it.id == wanted }) wanted else loaded.tabs.first().id
            // The folder on the screen first, then the ones a swipe leads to.
            val first = shownOf(_state.value.selectedFolderId)
            val firstPage = page(first)
            _state.update { s ->
                s.copy(
                    folders = loaded.tabs,
                    selectedFolderId = shownOf(s.selectedFolderId),
                    pages = s.pages.filterKeys { id -> loaded.tabs.any { it.id == id } } + (first to firstPage),
                    loading = false,
                    libraryEmpty = loaded.total == 0,
                    settings = loaded.settings,
                    signedIn = loaded.signedIn,
                    sourceNames = loaded.names,
                    resume = loaded.resume,
                ).keepShownSelected()
            }
            val others = loaded.tabs.map { it.id }.filter { it != first }.associateWith { page(it) }
            _state.update { it.copy(pages = it.pages + others).keepShownSelected() }
            if (_state.value.selecting) actionChecks.trySend(Unit)
        } catch (e: CoreException) {
            _state.update { it.copy(loading = false, result = BulkResult(null, 1, e.uiText())) }
        }
    }

    /** A title that left the folder isn't selected any more. */
    private fun LibraryUiState.keepShownSelected(): LibraryUiState {
        if (selected.isEmpty()) return this
        val shown = items.mapTo(HashSet()) { it.titleId }
        return copy(selected = selected.filterTo(HashSet()) { it in shown })
    }

    private class Loaded(
        val tabs: List<FolderTab>,
        /** Place of each title in History. */
        val rank: Map<Long, Int>,
        val total: Int,
        val settings: AppSettings,
        val signedIn: Boolean,
        val names: Map<String, String>,
        val resume: HistoryEntry?,
    )
}
