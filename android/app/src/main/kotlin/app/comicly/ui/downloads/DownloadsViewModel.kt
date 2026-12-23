package app.comicly.ui.downloads

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.DownloadItem
import app.comicly.core.DownloadState
import app.comicly.data.CoreGateway
import app.comicly.downloads.DownloadPause
import app.comicly.downloads.HoldReason
import app.comicly.downloads.chapterNumber
import app.comicly.downloads.isChallenge
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class DownloadRow(val item: DownloadItem, val coverUrl: String? = null) {
    /** Waiting rows can be reordered; the one running and failed ones can't. */
    val canMove: Boolean
        get() = item.state == DownloadState.QUEUED || item.state == DownloadState.PAUSED ||
            item.state == DownloadState.WAITING_TO_UPSCALE

    val running: Boolean
        get() = item.state == DownloadState.DOWNLOADING || item.state == DownloadState.UPSCALING
}

enum class SectionKind(@param:StringRes val header: Int) {
    DOWNLOADING(R.string.downloads_section_downloading),
    UPSCALING(R.string.downloads_section_upscaling),
    WAITING(R.string.downloads_section_waiting),
    FAILED(R.string.downloads_section_failed),
}

data class DownloadSection(val kind: SectionKind, val rows: List<DownloadRow>)

/** The queue in sections, in the order the core lists them. */
fun sectionsOf(rows: List<DownloadRow>): List<DownloadSection> = rows
    .groupBy {
        when (it.item.state) {
            DownloadState.DOWNLOADING -> SectionKind.DOWNLOADING
            DownloadState.UPSCALING -> SectionKind.UPSCALING
            DownloadState.FAILED -> SectionKind.FAILED
            else -> SectionKind.WAITING
        }
    }
    .map { DownloadSection(it.key, it.value) }

/** "Ch. 12", or the chapter's own name when it has no number. */
fun chapterLabel(item: DownloadItem): UiText = item.chapter.number
    ?.let { UiText.res(R.string.downloads_chapter_short, chapterNumber(it)) }
    ?: UiText.Plain(item.chapter.title?.takeIf { it.isNotBlank() } ?: item.chapter.key)

/** The second line of a row. */
fun detailOf(item: DownloadItem, waitingForNetwork: Boolean): UiText {
    val done = item.pagesDone.toInt()
    val total = item.pageCount?.toInt()
    val scale = item.upscale.toInt()
    return when (item.state) {
        DownloadState.UPSCALING ->
            if (total != null) UiText.res(R.string.downloads_upscaling_pages, done, total, scale)
            else UiText.res(R.string.downloads_upscaling, scale)
        DownloadState.WAITING_TO_UPSCALE -> UiText.res(R.string.downloads_waiting_upscale)
        DownloadState.DOWNLOADING ->
            if (total != null) UiText.res(R.string.downloads_pages, done, total) else UiText.res(R.string.downloads_starting)
        DownloadState.PAUSED ->
            UiText.res(if (waitingForNetwork) R.string.downloads_waiting_network else R.string.downloads_paused)
        DownloadState.FAILED -> UiText.res(
            when {
                item.isChallenge -> R.string.downloads_failed_check
                // The core's messages say what kind of failure it was; their text isn't shown.
                item.error?.contains("network error") == true -> R.string.downloads_failed_network
                item.error?.contains("source") == true -> R.string.downloads_failed_source
                else -> R.string.downloads_failed
            },
        )
        DownloadState.QUEUED ->
            if (scale > 0) UiText.res(R.string.downloads_waiting_then_upscale, scale) else UiText.res(R.string.downloads_waiting)
    }
}

/** Applies a progress report to its row; every other row stays the same object. */
fun withProgress(rows: List<DownloadRow>, id: Long, done: UInt, total: UInt): List<DownloadRow> {
    val index = rows.indexOfFirst { it.item.id == id }
    if (index < 0) return rows
    val row = rows[index]
    // A late report must not wake a paused row.
    val running = when (row.item.state) {
        DownloadState.QUEUED, DownloadState.DOWNLOADING -> DownloadState.DOWNLOADING
        DownloadState.WAITING_TO_UPSCALE, DownloadState.UPSCALING -> DownloadState.UPSCALING
        else -> return rows
    }
    val item = row.item.copy(state = running, pagesDone = done, pageCount = total)
    return rows.toMutableList().also { it[index] = row.copy(item = item) }
}

/** The queue button in the top bar, or none when there's nothing to pause or resume. */
enum class QueueAction { PAUSE, RESUME }

fun queueAction(rows: List<DownloadRow>, held: Set<HoldReason>): QueueAction? {
    val pending = rows.filter { it.item.state != DownloadState.FAILED }
    return when {
        pending.isEmpty() -> null
        // A queue the app holds still counts as running for the user: pressing pauses it for real.
        held.isEmpty() && pending.any { it.item.state == DownloadState.PAUSED } && pending.none { it.running } -> QueueAction.RESUME
        else -> QueueAction.PAUSE
    }
}

data class DownloadsUiState(
    val loading: Boolean = true,
    val rows: List<DownloadRow> = emptyList(),
    val held: Set<HoldReason> = emptySet(),
    val usedBytes: Long = 0,
    val message: UiText? = null,
) {
    val sections: List<DownloadSection> get() = sectionsOf(rows)
    val action: QueueAction? get() = queueAction(rows, held)
    val waitingForNetwork: Boolean get() = HoldReason.NETWORK in held
}

/** L11: shows the core's queue; every action is a core call (pausing through [DownloadPause]). */
class DownloadsViewModel(private val core: CoreGateway, private val pause: DownloadPause) : ViewModel() {
    private val _state = MutableStateFlow(DownloadsUiState())
    val state: StateFlow<DownloadsUiState> = _state.asStateFlow()

    private var covers: Map<Pair<String, String>, String?> = emptyMap()

    // One reload at a time, so an older answer never lands on top of a newer one.
    private val loading = Mutex()

    init {
        viewModelScope.launch {
            pause.held.collect { held -> _state.update { it.copy(held = held) } }
        }
        viewModelScope.launch {
            core.events.collect { event ->
                when (event) {
                    CoreEvent.DownloadsChanged -> load()
                    is CoreEvent.DownloadProgress -> progress(event.id, event.pagesDone, event.pageCount)
                    is CoreEvent.ChapterDownloaded -> loadSize()
                    else -> Unit
                }
            }
        }
        viewModelScope.launch { load() }
    }

    private suspend fun load() = loading.withLock { reload() }

    private suspend fun reload() = attempt {
        val items = core.call { downloads() }
        if (items.any { (it.sourceId to it.mangaKey) !in covers }) {
            // Queue items carry no cover: take it from the library or the history.
            val known = core.call {
                history(500u, 0u).associate { (it.sourceId to it.key) to it.coverUrl } +
                    library(null).associate { (it.sourceId to it.key) to it.coverUrl }
            }
            covers = items.associate { (it.sourceId to it.mangaKey) to known[it.sourceId to it.mangaKey] }
        }
        val used = core.call { downloadSize(null, null) }.toLong()
        _state.update { s ->
            s.copy(loading = false, usedBytes = used, rows = items.map { DownloadRow(it, covers[it.sourceId to it.mangaKey]) })
        }
    }

    private suspend fun loadSize() = attempt {
        val used = core.call { downloadSize(null, null) }.toLong()
        _state.update { it.copy(usedBytes = used) }
    }

    private fun progress(id: Long, done: UInt, total: UInt) =
        _state.update { it.copy(rows = withProgress(it.rows, id, done, total)) }

    fun togglePause() = act {
        if (_state.value.action == QueueAction.RESUME) pause.userResume() else pause.userPause()
    }

    fun cancel(id: Long) = act { core.call { cancelDownload(id) } }

    fun cancelAll() = act { core.call { cancelAllDownloads() } }

    fun retry(id: Long) = act { core.call { retryDownload(id) } }

    /** A failed item asked for a browser check: pass it, then retry (the check paused the queue). */
    fun passCheckAndRetry(row: DownloadRow) = act {
        val url = row.item.error ?: return@act
        if (core.challenges.pass(url) != null) {
            core.call { retryDownload(row.item.id) }
            pause.userResume()
        }
    }

    /** Moves a waiting row [by] places among the waiting rows (negative: up). */
    fun move(id: Long, by: Int) {
        // The core's index counts the queue without failed items; the running one stays first.
        val rows = _state.value.rows
        val queue = rows.filter { it.item.state != DownloadState.FAILED }
        val from = queue.indexOfFirst { it.item.id == id }
        val first = queue.indexOfFirst { it.canMove }
        if (from < 0 || !queue[from].canMove) return
        val to = (from + by).coerceIn(first, queue.lastIndex)
        if (to == from) return
        // Shown at once, so the dragged row doesn't jump back while the core answers.
        val moved = queue.toMutableList().apply { add(to, removeAt(from)) }
        _state.update { it.copy(rows = moved + rows.filter { r -> r.item.state == DownloadState.FAILED }) }
        act { core.call { moveDownload(id, to.toUInt()) } }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun act(block: suspend () -> Unit) {
        viewModelScope.launch { attempt(block) }
    }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(loading = false, message = e.uiText()) }
        }
    }
}
