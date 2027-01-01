package app.comicly.ui.settings

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.AppSettings
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.Folder
import app.comicly.core.FolderKind
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.data.messageRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Current [AppSettings], kept fresh from [CoreEvent.SettingsChanged]. Used by the activity to
 * theme the whole app and by Settings › Appearance (T2) to edit them.
 */
class AppearanceViewModel(private val core: CoreGateway) : ViewModel() {
    private val _settings = MutableStateFlow<AppSettings?>(null)
    val settings: StateFlow<AppSettings?> = _settings.asStateFlow()

    private val _error = MutableStateFlow<Int?>(null)
    val error: StateFlow<Int?> = _error.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.SettingsChanged) reload() }
        }
        viewModelScope.launch { reload() }
    }

    fun setTheme(theme: Theme) = update { it.copy(theme = theme) }
    fun setTrueBlack(enabled: Boolean) = update { it.copy(trueBlack = enabled) }

    /** 0xRRGGBB, or null for lime. */
    fun setAccent(color: UInt?) = update { it.copy(accentColor = color) }

    /** Portrait columns on phones; the core accepts 2–5. */
    fun setGridColumns(columns: Int) = update { it.copy(gridColumnsPortrait = columns.coerceIn(2, 5).toUByte()) }

    /** Landscape / tablet columns; the core accepts 2–10. */
    fun setGridColumnsLandscape(columns: Int) = update { it.copy(gridColumnsLandscape = columns.coerceIn(2, 10).toUByte()) }

    fun errorShown() = _error.update { null }

    /** Any other settings change: start from the current settings and copy (core-api.md). */
    fun update(change: (AppSettings) -> AppSettings) {
        val current = _settings.value ?: return
        val next = change(current)
        if (next == current) return
        _settings.value = next // optimistic; the core event confirms it
        viewModelScope.launch {
            try {
                core.setSettings(next)
            } catch (e: CoreException) {
                _error.value = e.messageRes()
                reload()
            }
        }
    }

    private suspend fun reload() {
        try {
            _settings.value = core.settings()
        } catch (e: CoreException) {
            _error.value = e.messageRes()
        }
    }
}

sealed interface FolderDialog {
    data object Create : FolderDialog
    data class Rename(val folder: Folder) : FolderDialog
    data class Delete(val folder: Folder) : FolderDialog
}

data class FoldersUiState(
    val trackerFolders: List<Folder> = emptyList(),
    val customFolders: List<Folder> = emptyList(),
    val dialog: FolderDialog? = null,
    @StringRes val dialogError: Int? = null,
    @StringRes val message: Int? = null,
    val busy: Boolean = false,
)

/** Settings › Library › Edit folders (T3): create, rename and delete custom folders. */
class FoldersViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(FoldersUiState())
    val state: StateFlow<FoldersUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.FoldersChanged) reload() }
        }
        viewModelScope.launch { reload() }
    }

    fun startCreate() = _state.update { it.copy(dialog = FolderDialog.Create, dialogError = null) }
    fun startRename(folder: Folder) = _state.update { it.copy(dialog = FolderDialog.Rename(folder), dialogError = null) }
    fun startDelete(folder: Folder) = _state.update { it.copy(dialog = FolderDialog.Delete(folder), dialogError = null) }
    fun dismissDialog() = _state.update { it.copy(dialog = null, dialogError = null) }
    fun clearDialogError() = _state.update { it.copy(dialogError = null) }
    fun messageShown() = _state.update { it.copy(message = null) }

    /** New order for custom folders (every custom id once). Optimistic; the core confirms. */
    fun reorder(ids: List<Long>) {
        val byId = _state.value.customFolders.associateBy { it.id }
        _state.update { s -> s.copy(customFolders = ids.mapNotNull { byId[it] }) }
        viewModelScope.launch {
            try {
                core.reorderFolders(ids)
            } catch (e: CoreException) {
                _state.update { it.copy(message = e.messageRes()) }
                reload()
            }
        }
    }

    /** Confirms the open dialog. [name] is ignored for deletes. */
    fun confirm(name: String = "") {
        val dialog = _state.value.dialog ?: return
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                when (dialog) {
                    FolderDialog.Create -> core.createFolder(name)
                    is FolderDialog.Rename -> core.renameFolder(dialog.folder.id, name)
                    is FolderDialog.Delete -> core.deleteFolder(dialog.folder.id)
                }
                _state.update { it.copy(dialog = null, dialogError = null, busy = false) }
                reload()
            } catch (e: CoreException) {
                val inDialog = e is CoreException.InvalidName || e is CoreException.DuplicateName
                _state.update {
                    if (inDialog) {
                        it.copy(dialogError = e.messageRes(), busy = false)
                    } else {
                        it.copy(dialog = null, message = e.messageRes(), busy = false)
                    }
                }
                if (!inDialog) reload()
            }
        }
    }

    private suspend fun reload() {
        try {
            val all = core.folders()
            _state.update { s ->
                s.copy(
                    trackerFolders = all.filter { it.kind == FolderKind.TRACKER_STATUS },
                    customFolders = all.filter { it.kind == FolderKind.CUSTOM },
                )
            }
        } catch (e: CoreException) {
            _state.update { it.copy(message = e.messageRes()) }
        }
    }
}
