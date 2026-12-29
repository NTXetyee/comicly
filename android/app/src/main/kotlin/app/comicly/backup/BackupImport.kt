package app.comicly.backup

import app.comicly.core.BackupSummary
import app.comicly.core.CoreEvent
import app.comicly.core.ImportResult
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.io.File
import java.io.InputStream
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where opening a backup is. */
enum class ImportStage {
    /** Nothing chosen yet. */
    NONE,
    READING,

    /** What's in the file, before anything changes. */
    PREVIEW,
    IMPORTING,
    DONE,
}

/** How far the search for sources is. */
data class SearchProgress(val done: Int, val total: Int, val found: Int)

data class ImportState(
    val stage: ImportStage = ImportStage.NONE,
    val summary: BackupSummary? = null,
    val installedSources: Int = 0,
    val useSettings: Boolean = false,
    /** Null while the file itself is going in: only the search for sources can be stopped. */
    val progress: SearchProgress? = null,
    val stopping: Boolean = false,
    val result: ImportResult? = null,
    val error: UiText? = null,
    /** "Find sources" runs, for titles that are in the library already. */
    val finding: Boolean = false,
    /** How many "Find sources" found; null before it ran. */
    val found: Int? = null,
    val findError: UiText? = null,
) {
    val working: Boolean get() = stage == ImportStage.READING || stage == ImportStage.IMPORTING

    /** One at a time: an import searches the sources too. */
    val busy: Boolean get() = working || finding
    val canStop: Boolean get() = stage == ImportStage.IMPORTING && progress != null && !stopping
}

/**
 * Opening a backup (T10): see what's in a file, import it, read what happened. The Backups page and the
 * welcome screen show the same one, and it goes on when the user leaves them. The core does all of it.
 */
class BackupImport(private val core: CoreGateway, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(ImportState())
    val state: StateFlow<ImportState> = _state.asStateFlow()

    /** The Backups page opens the file picker by itself: the user already said "Open a backup" elsewhere. */
    var pickWhenShown = false

    /** The core reads files by path, so the picked document is copied here until the import is over. */
    private var file: File? = null

    /** Reads the picked document and shows what is in it. Changes nothing. */
    fun open(stream: () -> InputStream?): Job = scope.launch {
        if (_state.value.busy) return@launch
        forget()
        _state.value = ImportState(ImportStage.READING, found = _state.value.found)
        val copy = withContext(io) { runCatching { copyOf(stream) }.getOrNull() }
        if (copy == null) {
            _state.update { it.copy(stage = ImportStage.NONE, error = UiText.res(app.comicly.R.string.backup_cant_open)) }
            return@launch
        }
        file = copy
        try {
            val summary = core.call { readBackup(copy.path) }
            val library = core.libraryCount()
            val sources = if (summary.titlesToMatch > 0u) core.installedSources().size else 0
            _state.update {
                it.copy(
                    stage = ImportStage.PREVIEW, summary = summary, installedSources = sources,
                    // A new phone wants everything back; a library in use keeps its settings unless asked.
                    useSettings = summary.hasSettings && library == 0,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            forget()
            _state.update { it.copy(stage = ImportStage.NONE, error = e.uiText()) }
        }
    }

    private fun copyOf(stream: () -> InputStream?): File? {
        val target = File.createTempFile("backup", ".tmp")
        val copied = runCatching { stream()?.use { from -> target.outputStream().use { from.copyTo(it) } } }.getOrNull()
        if (copied == null) target.delete()
        return target.takeIf { copied != null }
    }

    fun setUseSettings(on: Boolean) = _state.update { it.copy(useSettings = on) }

    fun import(): Job = scope.launch {
        val s = _state.value
        val path = file?.path ?: return@launch
        val summary = s.summary ?: return@launch
        if (s.stage != ImportStage.PREVIEW || s.busy) return@launch
        _state.update { it.copy(stage = ImportStage.IMPORTING, progress = null, stopping = false, error = null) }
        val watching = watch()
        try {
            val result = core.call { importBackup(path, summary.hasSettings && s.useSettings) }
            forget()
            _state.update { it.copy(stage = ImportStage.DONE, summary = null, result = result, found = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Nothing went in: the preview is still true and Import can be pressed again.
            _state.update { it.copy(stage = ImportStage.PREVIEW, error = e.uiText()) }
        } finally {
            watching.cancel()
        }
    }

    /** Stops the search for sources; everything added so far stays. */
    fun stop() {
        if (!_state.value.canStop) return
        _state.update { it.copy(stopping = true) }
        scope.launch { runCatching { core.call { cancelImport() } } }
    }

    /** Back to nothing chosen: Cancel in the preview, Close on the result. */
    fun clear() {
        if (_state.value.working) return
        forget()
        _state.update { ImportState(finding = it.finding, progress = it.progress, found = it.found, findError = it.findError) }
    }

    /** Searches the installed sources again for every title without one. */
    fun findSources(): Job = scope.launch {
        if (_state.value.busy) return@launch
        _state.update { it.copy(finding = true, progress = null, found = null, findError = null) }
        val watching = watch()
        try {
            val found = core.call { findMissingSources() }.toInt()
            _state.update { it.copy(found = found) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(findError = e.uiText()) }
        } finally {
            watching.cancel()
            _state.update { it.copy(finding = false, progress = null) }
        }
    }

    /** The Backups page opens anew: what "Find sources" said last time is old news. */
    fun forgetFound() = _state.update { if (it.finding) it else it.copy(found = null, findError = null) }

    // Listening before the call starts, so no count is missed.
    private fun watch(): Job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
        core.events.collect { event ->
            if (event is CoreEvent.Importing && event.total > 0u) {
                _state.update { it.copy(progress = SearchProgress(event.done.toInt(), event.total.toInt(), event.found.toInt())) }
            }
        }
    }

    private fun forget() {
        file?.delete()
        file = null
    }

    companion object {
        private val instances = WeakHashMap<CoreGateway, BackupImport>()

        /** The one importer of this core. */
        @Synchronized
        fun of(core: CoreGateway): BackupImport = instances.getOrPut(core) { BackupImport(core) }
    }
}

/** Titles imported from an app whose sources can't be installed here (the core's ids for them). */
fun isFromAnotherApp(sourceId: String): Boolean = sourceId.startsWith("mihon:") || sourceId.startsWith("paperback:")
