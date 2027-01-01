package app.comicly.ui.reader

import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.Chapter
import app.comicly.core.ChapterProgress
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.MangaStatus
import app.comicly.core.Page
import app.comicly.core.ReadingMode
import app.comicly.core.TitleReadingMode
import app.comicly.core.TitleUpscale
import app.comicly.core.UpscaleKey
import app.comicly.core.UpscaleModel
import app.comicly.core.UpscaleSettings
import app.comicly.core.adjacentChapters
import app.comicly.data.CoreGateway
import app.comicly.data.PageFiles
import app.comicly.ui.ReaderRequest
import app.comicly.ui.common.UiText
import app.comicly.ui.common.displayName
import app.comicly.ui.common.uiText
import app.comicly.upscale.LiveUpscaler
import app.comicly.upscale.UpscaleStatus
import app.comicly.upscale.Upscaler
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

val ReadingMode.isPaged: Boolean get() = this == ReadingMode.LEFT_TO_RIGHT || this == ReadingMode.RIGHT_TO_LEFT

data class ReaderState(
    val mangaTitle: String = "",
    /** The title's chapters as the source lists them. */
    val chapters: List<Chapter> = emptyList(),
    val chapter: Chapter? = null,
    val previous: Chapter? = null,
    val next: Chapter? = null,
    val pages: List<Page> = emptyList(),
    /** Counts opened chapters: a new one means new pages, even for the same chapter. */
    val generation: Int = 0,
    val loading: Boolean = true,
    val error: UiText? = null,
    val mode: ReadingMode = ReadingMode.RIGHT_TO_LEFT,
    val titleMode: TitleReadingMode = TitleReadingMode.DEFAULT,
    val settings: AppSettings? = null,
    /** "Crop borders" works for this title, the way it is read now. */
    val canCrop: Boolean = true,
    val roomForTwo: Boolean = false,
    /** Pages wider than tall (a double spread in one image): they stand alone. */
    val wide: Set<Int> = emptySet(),
    val upscale: ReaderUpscale = ReaderUpscale(),
    /** "Mark as completed?" is asked for this library title. */
    val askCompleted: Long? = null,
    val closed: Boolean = false,
    /** Closing leads to the title's page, wherever the reader was opened from. */
    val toTitle: Boolean = false,
) {
    val doublePage: Boolean get() = settings?.readerPageLayout?.isDouble(roomForTwo) ?: false

    /** The paged modes' spreads. The end-of-chapter page (R5) comes after the last one. */
    val spreads: List<Spread> by lazy {
        val alone = wide + pages.indices.filter { pages[it].url == null }
        buildSpreads(pages.size, doublePage, alone)
    }

    /** Index of the spread that shows a page; the first one for a page that isn't there. */
    fun spreadOf(page: Int): Int = spreads.indexOfFirst { page in it }.coerceAtLeast(0)
}

/** Upscaling while reading this title (R3). */
data class ReaderUpscale(
    /** The title's own choice, or what Settings › Upscaling says. */
    val choice: TitleUpscale? = null,
    val settings: UpscaleSettings? = null,
    /** What this device can do. */
    val status: UpscaleStatus = UpscaleStatus(),
    /** The open chapter was saved upscaled at this scale, so there is nothing left to do for it; 0 if not. */
    val chapterScale: Int = 0,
) {
    /** The model that runs: the chosen one, or the other where only that can. Null when nothing can. */
    val model: UpscaleModel? get() = choice?.let { status.resolve(it.model) }

    /** Pages are upscaled while reading. */
    val active: Boolean get() = choice?.on == true && model != null && chapterScale == 0
}

/** A chapter in the reader's chapter list (R4). */
data class ReaderChapterRow(val chapter: Chapter, val progress: ChapterProgress?, val downloaded: Boolean, val upscaled: Int)

/**
 * The reader (R1–R5). Chapter order, read state, the resume point and the reading mode come from
 * the core; this keeps the page on screen, reports it as progress, and moves between chapters.
 */
class ReaderViewModel(
    private val core: CoreGateway,
    val request: ReaderRequest,
    files: PageFiles,
    private val saved: SavedStateHandle = SavedStateHandle(),
    bitmapBudget: Int = 128 * 1024 * 1024,
    private val now: () -> Long = System::currentTimeMillis,
    private val upscaler: Upscaler? = null,
) : ViewModel() {
    private val _state = MutableStateFlow(ReaderState())
    val state: StateFlow<ReaderState> = _state.asStateFlow()

    private val _page = MutableStateFlow(0)

    /** The 0-based page on screen (the last page of a spread). Apart from [state]: it changes with every turn. */
    val page: StateFlow<Int> = _page.asStateFlow()

    val store = PageStore(files, viewModelScope, bitmapBudget)

    private val live = upscaler?.let { LiveUpscaler(core, it, files, viewModelScope, ::onUpscaled) }

    /** What the upscaled pages on screen were made with. */
    private var upscaledWith: Pair<UpscaleModel, UInt>? = null
    private var scheduling: Job? = null
    private val reloaded = HashSet<Int>()

    /** The source's word on whether the title is still running; asked for at its last chapter. */
    private var status: MangaStatus? = null
    private var completionAsked = false
    private var loading: Job? = null

    // Progress outlives the screen: the last page is still written after the reader closes.
    private val recording = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recordOrder = Mutex()
    private var recordedPage = -1
    private var pendingPage = -1

    /** The page the open chapter was asked to start at. */
    private var wantedPage = 0
    private var lastRecorded = Long.MIN_VALUE / 2

    init {
        store.onSize = ::onSize
        store.onReload = ::onReload
        open()
        viewModelScope.launch {
            core.events.filter { it is CoreEvent.SettingsChanged }.collect { reloadSettings() }
        }
        if (upscaler != null) {
            viewModelScope.launch {
                upscaler.status.collect { status -> changeUpscale { it.copy(status = status) } }
            }
        }
    }

    // Opening ------------------------------------------------------------------------------------

    /** Opens the title at the requested chapter, or where it was left. Also the error page's retry. */
    fun open() {
        loading?.cancel()
        loading = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null) }
            try {
                reloadSettings()
                val chapters = chapters()
                _state.update { it.copy(chapters = chapters) }
                launch { loadTitle() }
                val key = saved.get<String>(CHAPTER) ?: request.chapterKey
                val chapter = chapters.firstOrNull { it.key == key }
                if (chapter != null) {
                    openChapter(chapter, saved[PAGE] ?: request.page ?: savedPage(chapter))
                } else {
                    val resume = core.call { resumePoint(request.sourceId, request.mangaKey) }
                    if (resume == null) fail(UiText.res(R.string.reader_no_chapters)) else openChapter(resume.chapter, resume.page.toInt())
                }
            } catch (e: CoreException) {
                fail(e.uiText())
            }
        }
    }

    private suspend fun chapters(): List<Chapter> {
        val stored = try {
            core.call { storedChapters(request.sourceId, request.mangaKey) }
        } catch (_: CoreException.TitleNotFound) {
            emptyList()
        }
        val known = request.chapterKey == null || stored.any { it.key == request.chapterKey }
        return if (stored.isNotEmpty() && known) stored else core.mangaWithChapters(request.sourceId, request.mangaKey).chapters
    }

    /** The saved page, unless the chapter was finished. */
    private suspend fun savedPage(chapter: Chapter): Int =
        core.call { chapterProgress(request.sourceId, request.mangaKey) }
            .firstOrNull { it.chapterKey == chapter.key && !it.read }?.page?.toInt() ?: 0

    private suspend fun loadTitle() {
        val name = runCatching {
            core.history(300, 0).firstOrNull { it.sourceId == request.sourceId && it.key == request.mangaKey }?.title
                ?: core.library(null).firstOrNull { it.sourceId == request.sourceId && it.key == request.mangaKey }?.name
        }.getOrNull()
        if (name != null) _state.update { it.copy(mangaTitle = name) } else loadDetails()
    }

    private suspend fun loadDetails() {
        val details = runCatching { core.call { mangaDetails(request.sourceId, request.mangaKey) } }.getOrNull() ?: return
        status = details.status
        _state.update { if (it.mangaTitle.isEmpty()) it.copy(mangaTitle = details.title) else it }
    }

    private fun fail(error: UiText) = _state.update { it.copy(loading = false, error = error, pages = emptyList()) }

    /** Opens a chapter of the title (chapter list). */
    fun goTo(chapter: Chapter) {
        if (chapter.key != _state.value.chapter?.key || _state.value.error != null) load(chapter, null)
    }

    fun nextChapter() {
        _state.value.next?.let { load(it, 0) }
    }

    fun previousChapter() {
        _state.value.previous?.let { load(it, 0) }
    }

    /** Back past the first page: the previous chapter's last one. */
    fun previousChapterEnd() {
        _state.value.previous?.let { load(it, LAST_PAGE) }
    }

    /** Try again after a chapter failed to load. */
    fun retry() {
        val chapter = _state.value.chapter
        // Where it was asked to open: [page] is still the last chapter's while nothing has loaded.
        if (chapter == null) open() else load(chapter, wantedPage)
    }

    private fun load(chapter: Chapter, page: Int?) {
        flush()
        loading?.cancel()
        loading = viewModelScope.launch {
            try {
                openChapter(chapter, page ?: savedPage(chapter))
            } catch (e: CoreException) {
                fail(e.uiText())
            }
        }
    }

    private suspend fun openChapter(chapter: Chapter, startPage: Int) {
        store.open(emptyList())
        reloaded.clear()
        recordedPage = -1
        pendingPage = -1
        wantedPage = startPage
        _state.update {
            it.copy(chapter = chapter, previous = null, next = null, pages = emptyList(), wide = emptySet(), loading = true, error = null)
        }
        scheduleUpscaling()
        saved[CHAPTER] = chapter.key
        saved[PAGE] = startPage.takeIf { it != LAST_PAGE }
        val around = core.call { adjacentChapters(_state.value.chapters, chapter.key) }
        _state.update { it.copy(previous = around.previous, next = around.next) }
        if (around.next == null && status == null) viewModelScope.launch { loadDetails() }
        val chapterScale = upscaledScales()[chapter.key] ?: 0
        val pages = core.sourceCall { pages(request.sourceId, request.mangaKey, chapter) }
        if (pages.isEmpty()) {
            fail(UiText.res(R.string.reader_no_pages))
            return
        }
        store.open(pages)
        val page = startPage.coerceIn(0, pages.lastIndex)
        _page.value = page
        _state.update {
            it.copy(pages = pages, generation = it.generation + 1, loading = false, upscale = it.upscale.copy(chapterScale = chapterScale))
        }
        // Opening a chapter counts: history shows it even before the first turn.
        report(if (_state.value.mode.isPaged) _state.value.run { spreads[spreadOf(page)].last } else page)
    }

    // Mode and settings --------------------------------------------------------------------------

    private suspend fun reloadSettings() {
        try {
            val settings = core.settings()
            val titleMode = core.call { titleReadingMode(request.sourceId, request.mangaKey) }
            val mode = core.call { effectiveReadingMode(request.sourceId, request.mangaKey) }
            // A webtoon's strip stays whole; a manga read as a strip has pages of its own.
            val canCrop = core.call { cropFits(request.sourceId, request.mangaKey) }
            store.crop = settings.readerCropBorders && canCrop
            _state.update { it.copy(settings = settings, titleMode = titleMode, mode = mode, canCrop = canCrop) }
            val upscaleSettings = core.call { upscaleSettings() }
            val choice = core.call { titleUpscale(request.sourceId, request.mangaKey) }
            changeUpscale { it.copy(choice = choice, settings = upscaleSettings) }
        } catch (_: CoreException) {
            // Keep reading with what we have.
        }
    }

    /** The title's own reading mode. The page on screen stays. */
    fun setTitleMode(mode: TitleReadingMode) {
        viewModelScope.launch {
            try {
                core.call { setTitleReadingMode(request.sourceId, request.mangaKey, mode) }
            } catch (_: CoreException) {
                return@launch
            }
            reloadSettings()
        }
    }

    /** Changes a reader setting; it applies to every title. */
    fun changeSettings(change: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            try {
                core.setSettings(change(core.settings()))
                reloadSettings()
            } catch (_: CoreException) {
                // The pane still shows the old value.
            }
        }
    }

    /** The window has room for two pages side by side (a tablet in landscape). */
    fun setRoomForTwo(room: Boolean) {
        if (_state.value.roomForTwo != room) _state.update { it.copy(roomForTwo = room) }
    }

    private fun onSize(page: Int, size: IntSize) {
        if (size.width > size.height && page !in _state.value.wide) _state.update { it.copy(wide = it.wide + page) }
    }

    // Upscaling ----------------------------------------------------------------------------------

    /** The title's own choice (R3); it stays with the title. */
    fun setUpscale(choice: TitleUpscale) {
        changeUpscale { it.copy(choice = choice) }
        viewModelScope.launch {
            try {
                core.call { setTitleUpscale(request.sourceId, request.mangaKey, choice) }
            } catch (_: CoreException) {
                reloadSettings()
            }
        }
    }

    private fun changeUpscale(change: (ReaderUpscale) -> ReaderUpscale) {
        _state.update { it.copy(upscale = change(it.upscale)) }
        scheduleUpscaling()
    }

    /** The page on screen first, then the ones ahead. Pages already upscaled another way go back to their originals. */
    private fun scheduleUpscaling() {
        val live = live ?: return
        scheduling?.cancel()
        val s = _state.value
        val chapter = s.chapter
        val choice = s.upscale.choice
        val model = s.upscale.model
        if (!s.upscale.active || chapter == null || choice == null || model == null || s.pages.isEmpty()) {
            live.schedule(emptyList())
            store.clearUpscaled()
            upscaledWith = null
            return
        }
        if (upscaledWith != model to choice.scale) {
            store.clearUpscaled()
            upscaledWith = model to choice.scale
        }
        val spread = s.spreads[s.spreadOf(_page.value)].takeIf { s.mode.isPaged }
        val current = spread?.first ?: _page.value
        val ahead = (s.upscale.settings?.pagesAhead ?: 3u) + if (spread?.second != null) 1u else 0u
        val skipTallerThan = s.upscale.settings?.skipTallerThan?.toInt() ?: 0
        scheduling = viewModelScope.launch {
            val order = core.call { upscaleOrder(current.toUInt(), s.pages.size.toUInt(), ahead, true) }.map { it.toInt() }
            live.schedule(
                order.filter { s.pages[it].url != null && !store.isUpscaled(it) }.map {
                    val key = UpscaleKey(request.sourceId, request.mangaKey, chapter.key, it.toUInt(), model, choice.scale)
                    LiveUpscaler.Request(s.pages[it], key, skipTallerThan, again = it in reloaded)
                },
            )
        }
    }

    private fun onUpscaled(key: UpscaleKey, file: File) {
        if (key.chapterKey != _state.value.chapter?.key || upscaledWith != key.model to key.scale) return
        reloaded -= key.page.toInt()
        viewModelScope.launch { store.setUpscaled(key.page.toInt(), file) }
    }

    /** Loaded again from the source: what was upscaled from the old image is no good either. */
    private fun onReload(page: Int) {
        reloaded += page
        scheduleUpscaling()
    }

    private suspend fun upscaledScales(): Map<String, Int> =
        runCatching { core.call { upscaledChapters(request.sourceId, request.mangaKey) } }.getOrDefault(emptyList())
            .associate { it.chapterKey to it.scale.toInt() }

    // Progress -----------------------------------------------------------------------------------

    /**
     * The page on screen. Written right away when the last write was a while ago or this is the
     * last page (which marks the chapter read); otherwise with the next report or [flush].
     */
    fun report(page: Int) {
        val pages = _state.value.pages
        if (page !in pages.indices) return
        _page.value = page
        saved[PAGE] = page
        store.prefetch(page + 1..page + (_state.value.settings?.readerPreloadPages?.toInt() ?: 4))
        scheduleUpscaling()
        if (page == recordedPage) {
            pendingPage = -1
            return
        }
        if (page != pages.lastIndex && now() - lastRecorded < PROGRESS_INTERVAL_MS) {
            pendingPage = page
            return
        }
        record(page)
    }

    /** Writes a page that was held back: leaving the reader, changing chapter, the app going away. */
    fun flush() {
        if (pendingPage >= 0) record(pendingPage)
    }

    private fun record(page: Int) {
        val chapter = _state.value.chapter ?: return
        val count = _state.value.pages.size
        pendingPage = -1
        recordedPage = page
        lastRecorded = now()
        recording.launch {
            recordOrder.withLock {
                try {
                    core.call { recordProgress(request.sourceId, request.mangaKey, chapter, page.toUInt(), count.toUInt()) }
                } catch (_: CoreException) {
                    // Best effort; reading goes on.
                }
            }
        }
    }

    override fun onCleared() = flush()

    // R4 chapter list ----------------------------------------------------------------------------

    suspend fun chapterRows(): List<ReaderChapterRow> {
        val (source, key) = request.sourceId to request.mangaKey
        val progress = runCatching { core.call { chapterProgress(source, key) } }.getOrDefault(emptyList()).associateBy { it.chapterKey }
        val downloaded = runCatching { core.call { downloadedChapters(source, key) } }.getOrDefault(emptyList()).toSet()
        val upscaled = upscaledScales()
        return _state.value.chapters.map { ReaderChapterRow(it, progress[it.key], it.key in downloaded, upscaled[it.key] ?: 0) }
    }

    // Leaving ------------------------------------------------------------------------------------

    /** "Return to title" on the last chapter's end page. */
    fun returnToTitle() {
        _state.update { it.copy(toTitle = true) }
        close()
    }

    /**
     * Leaves the reader. At the end of the title's last chapter it first asks to mark the title
     * completed: when the setting is on, the title is in the library and not in Completed yet, and
     * the source doesn't call it ongoing (an ongoing series' newest chapter isn't its end).
     */
    fun close() {
        flush()
        val s = _state.value
        val atEnd = s.pages.isNotEmpty() && s.next == null && _page.value >= s.pages.lastIndex
        val running = status == MangaStatus.ONGOING || status == MangaStatus.HIATUS
        if (completionAsked || !atEnd || running || s.settings?.readerAskMarkCompleted != true) {
            _state.update { it.copy(closed = true) }
            return
        }
        completionAsked = true
        viewModelScope.launch {
            val title = completableTitle()
            _state.update { if (title == null) it.copy(closed = true) else it.copy(askCompleted = title) }
        }
    }

    private suspend fun completableTitle(): Long? = try {
        val entry = core.library(null).firstOrNull { it.sourceId == request.sourceId && it.key == request.mangaKey }
        val completed = core.folders().firstOrNull { it.statusKey == "completed" }?.id
        entry?.titleId?.takeIf { completed == null || completed !in core.titleFolders(it) }
    } catch (_: CoreException) {
        null
    }

    /** The preferred tracker's name when signed in, to say that it is updated too. */
    suspend fun trackerName(): String? = runCatching {
        core.call { preferredTracker().let { tracker -> if (trackerAccount(tracker) != null) tracker.displayName else null } }
    }.getOrNull()

    fun answerCompleted(mark: Boolean) {
        val title = _state.value.askCompleted
        if (mark && title != null) {
            // After the page that finished the chapter; nothing is lost if it fails (the title page still offers it).
            recording.launch { recordOrder.withLock { runCatching { core.call { markTitleCompleted(title) } } } }
        }
        _state.update { it.copy(askCompleted = null, closed = true) }
    }

    fun stopAskingCompleted() {
        recording.launch { runCatching { core.setSettings(core.settings().copy(readerAskMarkCompleted = false)) } }
        answerCompleted(false)
    }

    companion object {
        /** Progress is written at most this often while reading; the last page always is. */
        const val PROGRESS_INTERVAL_MS = 1000L

        /** Opening a chapter on this page means its last one. */
        const val LAST_PAGE = Int.MAX_VALUE

        // Navigation puts its own arguments into the same handle, a page of -1 among them: no name twice.
        private const val CHAPTER = "open_chapter"
        private const val PAGE = "open_page"
    }
}
