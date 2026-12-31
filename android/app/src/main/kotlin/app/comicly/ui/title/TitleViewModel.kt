package app.comicly.ui.title

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.backup.isFromAnotherApp
import app.comicly.core.Chapter
import app.comicly.core.Core
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.ExportProgress
import app.comicly.core.Folder
import app.comicly.core.MangaDetails
import app.comicly.core.ResumePoint
import app.comicly.data.CoreGateway
import app.comicly.files.OWN_FILES
import app.comicly.tracking.TrackerCalls
import app.comicly.ui.common.ExportDestination
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import app.comicly.ui.tracking.TitleTracking
import app.comicly.ui.tracking.loadTitleTracking
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The export dialog: running, then what came of it (until it is closed). */
sealed interface ExportState {
    val name: String

    data class Running(
        override val name: String,
        val chapters: Int,
        val pagesDone: Int = 0,
        val pageCount: Int = 0,
        val cancelling: Boolean = false,
    ) : ExportState

    data class Done(override val name: String) : ExportState
    data class Failed(override val name: String, val reason: UiText) : ExportState
}

data class TitleUiState(
    val sourceId: String = "",
    val key: String = "",
    val loading: Boolean = true,
    /** From the details, or what the library remembers when they can't be loaded. */
    val title: String = "",
    val coverUrl: String? = null,
    val details: MangaDetails? = null,
    val sourceName: String = "",
    /** B11: the source was uninstalled. */
    val sourceMissing: Boolean = false,
    /** Showing stored chapters because the source couldn't be reached. */
    val offline: Boolean = false,
    /** Source order: newest first. */
    val rows: List<ChapterRow> = emptyList(),
    val resume: ResumePoint? = null,
    /** Library title id, or null when not in the library. */
    val titleId: Long? = null,
    val inCompletedFolder: Boolean = false,
    val folders: List<Folder> = emptyList(),
    /** Folders this title is in (only when in the library). */
    val titleFolders: Set<Long> = emptySet(),
    /** Folder picker open (add, or edit folders). */
    val pickingFolders: Boolean = false,
    val busy: Boolean = false,
    /** Chapter keys picked for the selection bar; empty when not selecting. */
    val selected: Set<String> = emptySet(),
    val export: ExportState? = null,
    val tracking: TitleTracking = TitleTracking(),
    val error: UiText? = null,
    val message: UiText? = null,
) {
    val inLibrary: Boolean get() = titleId != null

    /** Made of files on this device: nothing to download or export, no other source, no web page. */
    val ownFiles: Boolean get() = sourceId == OWN_FILES

    /** Imported from an app whose sources can't be installed here: only another source helps. */
    val fromAnotherApp: Boolean get() = sourceMissing && isFromAnotherApp(sourceId)
    val selecting: Boolean get() = selected.isNotEmpty()
    val selectedRows: List<ChapterRow> by lazy { rows.filter { it.key in selected } }

    /** There is something to show besides an error: details, or what was saved before. */
    val hasContent: Boolean get() = details != null || inLibrary || rows.isNotEmpty()
    val offersCompleted: Boolean by lazy {
        offersMarkCompleted(inLibrary, rows, resume?.chapter?.key, details?.status, inCompletedFolder)
    }
    val unreadToDownload: Int by lazy { if (ownFiles) 0 else rows.count { !it.isRead && it.canDownload } }
    val allToDownload: Int by lazy { if (ownFiles) 0 else rows.count { it.canDownload } }
    val exportable: List<ChapterRow> by lazy { if (ownFiles) emptyList() else rows.filter(::opens) }
    val unreadToUpscale: Int by lazy { rows.count { !it.isRead && canUpscale(it) } }

    /** Without the source only what is already downloaded can be upscaled. */
    fun canUpscale(row: ChapterRow): Boolean = !ownFiles && row.canDownloadUpscaled && (row.downloaded || !sourceMissing)

    /** Without the source only downloaded chapters open. */
    fun opens(row: ChapterRow): Boolean = row.downloaded || (!row.locked && !sourceMissing)

    /** Null when Start / Continue would lead nowhere. */
    val resumeTarget: ResumePoint? get() = resume?.takeIf { r -> !sourceMissing || rows.any { it.key == r.chapter.key && it.downloaded } }

    /** This chapter or one before it (in reading order) is unread: "Mark previous as read" applies. */
    fun hasUnreadFrom(key: String): Boolean {
        val index = rows.indexOfFirst { it.key == key }
        return index >= 0 && rows.subList(index, rows.size).any { !it.isRead }
    }
}

private typealias ExportRun = Core.(String, String, List<String>, String, ExportProgress) -> Boolean

/** M1–M5: details, chapters and their actions, library and folders. Records the title in History. */
class TitleViewModel(
    private val core: CoreGateway,
    private val sourceId: String,
    private val key: String,
    private val calls: TrackerCalls = TrackerCalls(core),
    private val runExport: ExportRun = { source, manga, keys, dest, progress -> exportCbz(source, manga, keys, dest, progress) },
) : ViewModel() {
    private val _state = MutableStateFlow(TitleUiState(sourceId, key))
    val state: StateFlow<TitleUiState> = _state.asStateFlow()

    /** Queue item id to chapter key, for download progress. */
    private var queueIds: Map<Long, String> = emptyMap()
    private var exportCancel = AtomicBoolean()

    init {
        viewModelScope.launch {
            core.events.collect { event ->
                when (event) {
                    CoreEvent.FoldersChanged -> loadFolders()
                    CoreEvent.LibraryChanged -> {
                        refreshLibraryState()
                        refreshProgress()
                        loadTracking()
                    }
                    CoreEvent.HistoryChanged -> refreshProgress()
                    CoreEvent.TrackersChanged -> {
                        refreshProgress()
                        loadTracking()
                    }
                    CoreEvent.DownloadsChanged -> refreshDownloads()
                    is CoreEvent.ChapterDownloaded -> if (event.sourceId == sourceId && event.mangaKey == key) refreshDownloads()
                    is CoreEvent.DownloadProgress -> onDownloadProgress(event)
                    else -> Unit
                }
            }
        }
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { core.mangaWithChapters(sourceId, key) }
                .onSuccess { result -> showLoaded(result.details, result.chapters) }
                .onFailure { e -> showStored(e.uiText()) }
        }
    }

    private suspend fun showLoaded(details: MangaDetails, chapters: List<Chapter>) {
        val titleId = details.inLibrary
        // Some sources give details without a cover; keep the one the library has.
        val cover = details.coverUrl?.takeIf { it.isNotBlank() } ?: stored().second
            ?: titleId?.let { id -> runCatching { core.call { titleCoverFallback(id) } }.getOrNull() }
        val sourceName = installedName() ?: sourceId
        val rows = withState(chapters.distinctBy { it.key }.map(::ChapterRow))
        _state.update {
            it.copy(
                loading = false, details = details, title = details.title, coverUrl = cover, sourceName = sourceName,
                sourceMissing = false, offline = false, rows = rows.first, resume = rows.second, titleId = titleId,
                selected = it.selected.intersect(rows.first.mapTo(HashSet(), ChapterRow::key)),
            )
        }
        // Needs the stored title (manga_with_chapters stores it). Incognito: the core records nothing.
        runCatching { core.recordOpened(sourceId, key) }
        loadFolders()
        loadTracking()
        pullTracker()
    }

    // Offline, or the source fails: the chapters the core stored last time, so downloaded ones
    // still open and progress still shows.
    private suspend fun showStored(error: UiText) {
        val installed = runCatching { core.installedSources() }.getOrNull()
        val source = installed?.firstOrNull { it.id == sourceId }
        val chapters = runCatching { core.call { storedChapters(sourceId, key) } }.getOrDefault(emptyList())
        val (name, cover) = stored()
        val titleId = libraryId()
        val rows = withState(chapters.distinctBy { it.key }.map(::ChapterRow))
        _state.update {
            it.copy(
                loading = false, error = error, title = it.details?.title ?: name.orEmpty(), coverUrl = it.coverUrl ?: cover,
                sourceName = source?.name ?: sourceId, sourceMissing = installed != null && source == null && sourceId != OWN_FILES,
                offline = chapters.isNotEmpty(), rows = rows.first, resume = rows.second, titleId = titleId,
            )
        }
        loadFolders()
        loadTracking()
    }

    /** The tracker line and tile; also after the tracking sheet closes. */
    fun reloadTracking() {
        viewModelScope.launch { loadTracking() }
    }

    private suspend fun loadTracking() {
        val id = _state.value.titleId
        val tracking = if (id == null) TitleTracking() else runCatching { loadTitleTracking(calls, id) }.getOrNull() ?: return
        _state.update { it.copy(tracking = tracking) }
    }

    private suspend fun installedName() = runCatching { core.installedSources() }.getOrNull()?.firstOrNull { it.id == sourceId }?.name

    /** Name and cover the core remembers from the library or History. */
    private suspend fun stored(): Pair<String?, String?> {
        runCatching { core.library(null) }.getOrNull()?.firstOrNull { it.sourceId == sourceId && it.key == key }
            ?.let { return it.name to it.coverUrl }
        val entry = runCatching { core.history(HISTORY_LOOKUP, 0) }.getOrNull()?.firstOrNull { it.sourceId == sourceId && it.key == key }
        return entry?.title to entry?.coverUrl
    }

    private suspend fun libraryId(): Long? =
        runCatching { core.library(null) }.getOrNull()?.firstOrNull { it.sourceId == sourceId && it.key == key }?.titleId

    /** The title can be added or removed from another tab's copy of this page. */
    private suspend fun refreshLibraryState() {
        val items = runCatching { core.library(null) }.getOrNull() ?: return
        val id = items.firstOrNull { it.sourceId == sourceId && it.key == key }?.titleId
        if (id == _state.value.titleId) return
        _state.update { it.copy(titleId = id) }
        loadFolders()
    }

    /**
     * Design, sync triggers: opening the title page fetches just this entry from the preferred
     * tracker, so a change made there shows here at once.
     */
    private suspend fun pullTracker() {
        val id = _state.value.titleId ?: return
        // Offline or signed out: the page shows what the last sync brought.
        if (runCatching { core.call { trackerPullTitle(id) } }.getOrDefault(false)) {
            refreshProgress()
            loadFolders()
        }
    }

    /** [rows] with read state, download state and the resume point from the core. */
    private suspend fun withState(rows: List<ChapterRow>): Pair<List<ChapterRow>, ResumePoint?> {
        if (rows.isEmpty()) return rows to null
        val (withProgress, resume) = applyProgress(rows)
        return applyDownloads(withProgress) to resume
    }

    // A failure leaves the rows as they are: the chapters still open.
    private suspend fun applyProgress(rows: List<ChapterRow>): Pair<List<ChapterRow>, ResumePoint?> = runCatching {
        val progress = core.call { chapterProgress(sourceId, key) }.associateBy { it.chapterKey }
        val resume = core.call { resumePoint(sourceId, key) }
        rows.map { row -> row.changedTo(row.copy(progress = progress[row.key], isResume = row.key == resume?.chapter?.key)) } to resume
    }.getOrDefault(rows to _state.value.resume)

    private suspend fun applyDownloads(rows: List<ChapterRow>): List<ChapterRow> = runCatching {
        val downloaded = core.call { downloadedChapters(sourceId, key) }.toHashSet()
        val upscaled = core.call { upscaledChapters(sourceId, key) }.associate { it.chapterKey to it.scale.toInt() }
        val queue = core.call { downloads() }.filter { it.sourceId == sourceId && it.mangaKey == key }
        queueIds = queue.associate { it.id to it.chapter.key }
        val byKey = queue.associateBy { it.chapter.key }
        rows.map { row ->
            val item = byKey[row.key]
            row.changedTo(
                row.copy(
                    downloaded = row.key in downloaded,
                    queueState = item?.state,
                    queueUpscale = item?.upscale?.toInt() ?: 0,
                    upscaledScale = upscaled[row.key] ?: 0,
                    downloadFraction = item?.let { fraction(it.pagesDone, it.pageCount) },
                ),
            )
        }
    }.getOrDefault(rows)

    // An unchanged row keeps its instance, so the list doesn't redraw it.
    private fun ChapterRow.changedTo(next: ChapterRow) = if (next == this) this else next

    private fun fraction(done: UInt, count: UInt?): Float? = count?.takeIf { it > 0u }?.let { done.toFloat() / it.toFloat() }

    private suspend fun refreshProgress() {
        if (_state.value.rows.isEmpty()) return
        val (rows, resume) = applyProgress(_state.value.rows)
        // Onto the current rows: a download change may have landed meanwhile.
        _state.update { s ->
            val fresh = rows.associateBy { it.key }
            s.copy(rows = s.rows.map { r -> fresh[r.key]?.let { r.changedTo(r.copy(progress = it.progress, isResume = it.isResume)) } ?: r }, resume = resume)
        }
    }

    private suspend fun refreshDownloads() {
        if (_state.value.rows.isEmpty()) return
        val fresh = applyDownloads(_state.value.rows).associateBy { it.key }
        _state.update { s ->
            s.copy(
                rows = s.rows.map { r ->
                    fresh[r.key]?.let {
                        r.changedTo(
                            r.copy(
                                downloaded = it.downloaded, queueState = it.queueState, queueUpscale = it.queueUpscale,
                                upscaledScale = it.upscaledScale, downloadFraction = it.downloadFraction,
                            ),
                        )
                    } ?: r
                },
            )
        }
    }

    private fun onDownloadProgress(event: CoreEvent.DownloadProgress) {
        val chapter = queueIds[event.id] ?: return
        val fraction = fraction(event.pagesDone, event.pageCount)
        _state.update { s -> s.copy(rows = s.rows.map { if (it.key == chapter) it.changedTo(it.copy(downloadFraction = fraction)) else it }) }
    }

    private suspend fun loadFolders() {
        val folders = runCatching { core.folders() }.getOrDefault(emptyList())
        val titleId = _state.value.titleId
        val inFolders = titleId?.let { runCatching { core.titleFolders(it) }.getOrNull() }?.toSet().orEmpty()
        val completed = folders.firstOrNull { it.statusKey == "completed" }?.id
        _state.update { it.copy(folders = folders, titleFolders = inFolders, inCompletedFolder = completed in inFolders) }
    }

    // Library -----------------------------------------------------------------------------------

    /**
     * "Add to library": uses the default folder when one is set (owner setting), otherwise opens
     * the folder picker. In the library, opens the picker to edit folders.
     */
    fun onLibraryButton() {
        val s = _state.value
        if (s.busy || !s.hasContent) return
        if (s.titleId != null) {
            _state.update { it.copy(pickingFolders = true) }
            return
        }
        viewModelScope.launch {
            val default = runCatching {
                core.settings().defaultFolderId?.takeIf { id -> core.folders().any { it.id == id } }
            }.getOrNull()
            if (default != null) add(listOf(default)) else _state.update { it.copy(pickingFolders = true) }
        }
    }

    /** Confirms the picker: adds with these folders, or updates the folders. */
    fun confirmFolders(folderIds: Set<Long>) {
        val titleId = _state.value.titleId
        _state.update { it.copy(pickingFolders = false) }
        if (titleId == null) {
            add(folderIds.toList())
        } else {
            work {
                core.setTitleFolders(titleId, folderIds.toList())
                loadFolders()
            }
        }
    }

    fun dismissPicker() = _state.update { it.copy(pickingFolders = false) }

    fun removeFromLibrary() {
        val titleId = _state.value.titleId ?: return
        work {
            core.removeFromLibrary(titleId)
            _state.update { it.copy(titleId = null, titleFolders = emptySet(), inCompletedFolder = false) }
        }
    }

    /** Every chapter read, moved to Completed, sent to the preferred tracker (core). */
    fun markCompleted() {
        val titleId = _state.value.titleId ?: return
        work {
            core.call { markTitleCompleted(titleId) }
            refreshProgress()
            loadFolders()
        }
    }

    private fun add(folderIds: List<Long>) = work {
        val id = core.addToLibrary(sourceId, key, folderIds)
        _state.update { it.copy(titleId = id) }
        loadFolders()
    }

    private fun work(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            attempt(block)
            _state.update { it.copy(busy = false) }
        }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(message = e.uiText()) }
        }
    }

    // Selection and chapter actions --------------------------------------------------------------

    fun toggle(chapterKey: String) = _state.update {
        it.copy(selected = if (chapterKey in it.selected) it.selected - chapterKey else it.selected + chapterKey)
    }

    fun selectAll() = _state.update { it.copy(selected = it.rows.mapTo(HashSet(), ChapterRow::key)) }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    // The selection ends once the rows show the new state.
    private fun onSelection(block: suspend (List<ChapterRow>) -> Unit) {
        val rows = _state.value.selectedRows
        if (rows.isEmpty()) return
        viewModelScope.launch {
            attempt { block(rows) }
            clearSelection()
        }
    }

    fun downloadSelected() = onSelection { download(it) }

    fun downloadUpscaledSelected() = onSelection { downloadUpscaled(it) }

    fun downloadUnreadUpscaled() {
        viewModelScope.launch { attempt { downloadUpscaled(_state.value.rows.filter { !it.isRead }) } }
    }

    private suspend fun downloadUpscaled(rows: List<ChapterRow>) {
        val chapters = rows.filter(_state.value::canUpscale).asReversed().map { it.chapter }
        if (chapters.isNotEmpty()) core.call { enqueueUpscaledDownloads(sourceId, key, chapters) }
        refreshDownloads()
    }

    fun downloadUnread() {
        viewModelScope.launch { attempt { download(_state.value.rows.filter { !it.isRead }) } }
    }

    fun downloadAll() {
        viewModelScope.launch { attempt { download(_state.value.rows) } }
    }

    private suspend fun download(rows: List<ChapterRow>) {
        // Oldest first, so the queue follows reading order (the source lists newest first).
        val chapters = rows.filter { !it.downloaded && !it.locked }.asReversed().map { it.chapter }
        if (chapters.isNotEmpty()) core.call { enqueueDownloads(sourceId, key, chapters) }
        refreshDownloads()
    }

    fun deleteSelectedDownloads() = onSelection { rows ->
        val keys = rows.filter { it.downloaded }.map { it.key }
        if (keys.isNotEmpty()) core.call { deleteDownloads(sourceId, key, keys) }
        refreshDownloads()
    }

    /** Works in incognito: it's an explicit action. */
    fun markSelected(read: Boolean) = onSelection { setRead(it, read) }

    /** Marks the selected chapter and every chapter before it (in reading order) as read. */
    fun markPreviousRead() = onSelection { picked ->
        // The source lists newest first, so the earlier chapters are the ones after it in the list.
        val rows = _state.value.rows
        val index = rows.indexOfFirst { it.key == picked.first().key }
        if (index >= 0) setRead(rows.subList(index, rows.size), true)
    }

    private suspend fun setRead(rows: List<ChapterRow>, read: Boolean) {
        val keys = rows.map { it.key }
        core.call { markRead(sourceId, key, keys, read) }
        refreshProgress()
    }

    // Export as CBZ -------------------------------------------------------------------------------

    /** The file name to offer in the save dialog; null (with a message) when there is none. */
    suspend fun exportName(chapterKeys: List<String>): String? {
        var name: String? = null
        attempt { name = core.call { exportFileName(sourceId, key, chapterKeys) } }
        return name
    }

    /**
     * Writes the chapters to a file in [cacheDir] (the core needs a path), then copies it to the
     * picked document. The temporary file goes in every case.
     */
    fun export(chapterKeys: List<String>, destination: ExportDestination, cacheDir: File) {
        if (chapterKeys.isEmpty() || _state.value.export is ExportState.Running) {
            runCatching { destination.discard() }
            return
        }
        val cancel = AtomicBoolean().also { exportCancel = it }
        _state.update { it.copy(export = ExportState.Running(destination.name, chapterKeys.size), selected = emptySet()) }
        viewModelScope.launch {
            val temp = File(cacheDir, "export-${UUID.randomUUID()}.tmp")
            var written = false
            val result: ExportState? = try {
                written = core.sourceCall {
                    runExport(sourceId, key, chapterKeys, temp.path, progressTo(cancel)) && copy(temp, destination, cancel)
                }
                if (written) ExportState.Done(destination.name) else null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The core reports file problems as database errors.
                val reason = if (e is CoreException.Database || e is IOException || e is SecurityException) {
                    UiText.res(R.string.export_write_failed)
                } else {
                    e.uiText()
                }
                ExportState.Failed(destination.name, reason)
            } finally {
                temp.delete()
                if (!written) runCatching { destination.discard() }
            }
            _state.update { it.copy(export = result) }
        }
    }

    private fun progressTo(cancel: AtomicBoolean) = object : ExportProgress {
        override fun progress(pagesDone: UInt, pageCount: UInt): Boolean {
            _state.update { s ->
                val running = s.export as? ExportState.Running ?: return@update s
                s.copy(export = running.copy(pagesDone = pagesDone.toInt(), pageCount = pageCount.toInt()))
            }
            return !cancel.get()
        }
    }

    private fun copy(from: File, destination: ExportDestination, cancel: AtomicBoolean): Boolean {
        from.inputStream().use { input ->
            destination.open().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    if (cancel.get()) return false
                    val n = input.read(buffer)
                    if (n < 0) return true
                    output.write(buffer, 0, n)
                }
            }
        }
    }

    fun cancelExport() {
        exportCancel.set(true)
        _state.update { s ->
            val running = s.export as? ExportState.Running ?: return@update s
            s.copy(export = running.copy(cancelling = true))
        }
    }

    fun dismissExport() = _state.update { if (it.export is ExportState.Running) it else it.copy(export = null) }

    fun messageShown() = _state.update { it.copy(message = null) }

    override fun onCleared() {
        exportCancel.set(true)
    }

    private companion object {
        const val HISTORY_LOOKUP = 500
    }
}
