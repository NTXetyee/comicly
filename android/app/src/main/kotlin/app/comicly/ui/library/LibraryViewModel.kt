package app.comicly.ui.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.LibraryItem
import app.comicly.data.CoreGateway
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One entry of the folder tab row. `id == null` is "All". */
data class FolderTab(val id: Long?, val name: String, val count: Int)

data class LibraryUiState(
    val folders: List<FolderTab> = listOf(FolderTab(null, "", 0)),
    val selectedFolderId: Long? = null,
    val items: List<LibraryItem> = emptyList(),
    val loading: Boolean = true,
) {
    val selectedIndex: Int get() = folders.indexOfFirst { it.id == selectedFolderId }.coerceAtLeast(0)
    val selectedFolder: FolderTab get() = folders[selectedIndex]
}

class LibraryViewModel(private val core: CoreGateway) : ViewModel() {
    private val _state = MutableStateFlow(LibraryUiState())
    val state: StateFlow<LibraryUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { event ->
                when (event) {
                    CoreEvent.FOLDERS_CHANGED, CoreEvent.LIBRARY_CHANGED -> reload()
                    CoreEvent.SETTINGS_CHANGED -> Unit
                }
            }
        }
        viewModelScope.launch { reload() }
    }

    fun selectFolder(id: Long?) {
        _state.update { it.copy(selectedFolderId = id) }
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        try {
            val folders = core.folders()
            val tabs = buildList {
                add(FolderTab(null, "", 0))
                folders.forEach { add(FolderTab(it.id, it.name, it.titleCount.toInt())) }
            }
            // A deleted folder falls back to All.
            val selected = _state.value.selectedFolderId.takeIf { id -> tabs.any { it.id == id } }
            val items = core.library(selected)
            _state.update { it.copy(folders = tabs, selectedFolderId = selected, items = items, loading = false) }
        } catch (e: CoreException) {
            _state.update { it.copy(loading = false) }
        }
    }
}
