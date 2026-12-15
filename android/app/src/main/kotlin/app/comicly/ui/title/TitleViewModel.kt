package app.comicly.ui.title

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.Chapter
import app.comicly.core.CoreEvent
import app.comicly.core.Folder
import app.comicly.core.MangaDetails
import app.comicly.data.CoreGateway
import app.comicly.data.userMessageRes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TitleUiState(
    val loading: Boolean = true,
    val details: MangaDetails? = null,
    val chapters: List<Chapter> = emptyList(),
    /** Library title id, or null when not in the library. */
    val titleId: Long? = null,
    val folders: List<Folder> = emptyList(),
    /** Folders this title is in (only when in the library). */
    val titleFolders: Set<Long> = emptySet(),
    /** Folder picker open (add, or edit folders). */
    val pickingFolders: Boolean = false,
    val busy: Boolean = false,
    @StringRes val error: Int? = null,
    @StringRes val message: Int? = null,
)

/** M1–M6: details and chapters; add to library with a folder picker. Records the title in History. */
class TitleViewModel(
    private val core: CoreGateway,
    private val sourceId: String,
    private val key: String,
) : ViewModel() {
    private val _state = MutableStateFlow(TitleUiState())
    val state: StateFlow<TitleUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.FOLDERS_CHANGED) loadFolders() }
        }
        load()
    }

    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            runCatching { core.mangaWithChapters(sourceId, key) }
                .onSuccess { result ->
                    _state.update {
                        it.copy(loading = false, details = result.details, chapters = result.chapters, titleId = result.details.inLibrary)
                    }
                    // Needs the stored title (manga_with_chapters stores it). Incognito: the core records nothing.
                    runCatching { core.recordOpened(sourceId, key) }
                    loadFolders()
                }
                .onFailure { e -> _state.update { it.copy(loading = false, error = e.userMessageRes()) } }
        }
    }

    /**
     * "Add to library": uses the default folder when one is set (owner setting), otherwise opens
     * the folder picker. In the library, opens the picker to edit folders.
     */
    fun onLibraryButton() {
        val s = _state.value
        if (s.busy || s.details == null) return
        if (s.titleId != null) {
            _state.update { it.copy(pickingFolders = true) }
            return
        }
        viewModelScope.launch {
            val default = runCatching { core.settings().defaultFolderId }.getOrNull()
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
            work { core.setTitleFolders(titleId, folderIds.toList()) }
            _state.update { it.copy(titleFolders = folderIds) }
        }
    }

    fun dismissPicker() = _state.update { it.copy(pickingFolders = false) }

    fun removeFromLibrary() {
        val titleId = _state.value.titleId ?: return
        _state.update { it.copy(pickingFolders = false) }
        work {
            core.removeFromLibrary(titleId)
            _state.update { it.copy(titleId = null, titleFolders = emptySet()) }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private fun add(folderIds: List<Long>) = work {
        val id = core.addToLibrary(sourceId, key, folderIds)
        _state.update { it.copy(titleId = id, titleFolders = folderIds.toSet()) }
    }

    private fun work(block: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            runCatching { block() }.onFailure { e -> _state.update { it.copy(message = e.userMessageRes()) } }
            _state.update { it.copy(busy = false) }
        }
    }

    private suspend fun loadFolders() {
        val folders = runCatching { core.folders() }.getOrDefault(emptyList())
        val titleId = _state.value.titleId
        val inFolders = titleId?.let { runCatching { core.titleFolders(it) }.getOrNull() }?.toSet().orEmpty()
        _state.update { it.copy(folders = folders, titleFolders = inFolders) }
    }
}
