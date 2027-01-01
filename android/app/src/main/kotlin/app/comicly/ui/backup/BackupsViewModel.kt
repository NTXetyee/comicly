package app.comicly.ui.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.backup.AutomaticBackups
import app.comicly.core.BackupSettings
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.UnsourcedTitle
import app.comicly.data.CoreGateway
import app.comicly.tracking.TrackerCalls
import app.comicly.ui.common.ExportDestination
import app.comicly.ui.common.UiText
import app.comicly.ui.common.displayName
import app.comicly.ui.common.uiText
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class BackupsUiState(
    val loading: Boolean = true,
    val saving: Boolean = false,
    /** Where the backup made just now went. */
    val savedTo: String? = null,
    val saveError: UiText? = null,
    val settings: BackupSettings? = null,
    /** The folder picked for automatic backups, in words. */
    val folder: String? = null,
    val folderFailed: Boolean = false,
    /** Library titles whose source isn't installed. */
    val unsourced: List<UnsourcedTitle> = emptyList(),
    /** Imported titles the tracker hasn't been told about. */
    val toSend: List<UnsourcedTitle> = emptyList(),
    val tracker: String = "",
    val sending: Boolean = false,
    /** How many Send sent; stays until the page is opened again. */
    val sent: Int? = null,
    val sendError: UiText? = null,
)

/** T10 Settings › Backups & import. Opening a backup is [app.comicly.backup.BackupImport]'s. */
class BackupsViewModel(
    private val core: CoreGateway,
    private val calls: TrackerCalls,
    private val automatic: AutomaticBackups,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _state = MutableStateFlow(BackupsUiState())
    val state: StateFlow<BackupsUiState> = _state.asStateFlow()

    // An import raises many changes in a row: one look a moment later.
    private val changes = Channel<Unit>(Channel.CONFLATED)

    init {
        viewModelScope.launch {
            core.events.collect {
                if (it == CoreEvent.LibraryChanged || it == CoreEvent.TrackersChanged || it == CoreEvent.SourcesChanged) changes.trySend(Unit)
            }
        }
        viewModelScope.launch {
            load()
            for (change in changes) {
                loadTitles()
                delay(300)
            }
        }
    }

    private suspend fun load() {
        loadSettings()
        loadTitles()
        _state.update { it.copy(loading = false) }
    }

    private suspend fun loadSettings() {
        val settings = runCatching { core.call { backupSettings() } }.getOrNull()
        _state.update { it.copy(settings = settings ?: it.settings, folder = automatic.store.name, folderFailed = automatic.store.failed) }
    }

    private suspend fun loadTitles() {
        try {
            val unsourced = core.call { titlesWithoutSource() }
            val toSend = core.call { importedTitlesToSend() }
            val tracker = calls.preferred().displayName
            _state.update { it.copy(unsourced = unsourced, toSend = toSend, tracker = tracker) }
        } catch (_: CoreException) {
            // What was shown stays; the next change asks again.
        }
    }

    fun suggestedName(): String = core.backupFileName()

    /** The core writes to a path, so the file goes to [cacheDir] first and from there to the picked document. */
    fun save(destination: ExportDestination, cacheDir: File) {
        if (_state.value.saving) return
        _state.update { it.copy(saving = true, savedTo = null, saveError = null) }
        viewModelScope.launch {
            val temp = File(cacheDir, "backup-${System.nanoTime()}.comicly")
            var error: UiText? = null
            try {
                core.call { createBackup(temp.path) }
                withContext(io) { destination.open().use { out -> temp.inputStream().use { it.copyTo(out) } } }
            } catch (e: CancellationException) {
                runCatching { destination.discard() }
                throw e
            } catch (e: Exception) {
                runCatching { destination.discard() }
                error = if (e is IOException || e is SecurityException) UiText.res(R.string.backup_cant_save) else e.uiText()
            } finally {
                temp.delete()
            }
            _state.update { it.copy(saving = false, savedTo = destination.name.takeIf { error == null }, saveError = error) }
        }
    }

    fun setAutomatic(on: Boolean) {
        val settings = _state.value.settings ?: return
        _state.update { it.copy(settings = settings.copy(automatic = on)) }
        viewModelScope.launch {
            runCatching { core.call { setBackupSettings(backupSettings().copy(automatic = on)) } }
            // Switched on, it shows at once that it works, or why it doesn't.
            if (on) automatic.run()
            loadSettings()
        }
    }

    fun setFolder(uri: String, name: String) {
        viewModelScope.launch {
            automatic.choose(uri, name)
            loadSettings()
        }
    }

    fun send() {
        if (_state.value.sending) return
        _state.update { it.copy(sending = true, sent = null, sendError = null) }
        viewModelScope.launch {
            var sent: Int? = null
            var error: UiText? = null
            try {
                sent = core.call { sendImportedTitles() }.toInt()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.uiText()
            }
            loadTitles()
            _state.update { it.copy(sending = false, sent = sent, sendError = error) }
        }
    }
}
