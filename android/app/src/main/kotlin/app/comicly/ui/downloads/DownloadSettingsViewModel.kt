package app.comicly.ui.downloads

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.data.CoreGateway
import app.comicly.downloads.hideFromGallery
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Location(
    val path: String,
    @param:StringRes val name: Int,
    /** Null when the card is missing. */
    val freeBytes: Long?,
    val selected: Boolean,
)

/**
 * The places to choose from: empty when there is only the phone. A missing card that is still the
 * chosen place is listed, so the user can move back to the phone.
 */
fun locationsOf(current: String, phone: File, cards: List<File>, free: (File) -> Long): List<Location> {
    val card = cards.firstOrNull { it.path == current }
    val missing = card == null && current != phone.path && current.startsWith("/storage/")
    if (cards.isEmpty() && !missing) return emptyList()
    return buildList {
        add(Location(phone.path, R.string.downloads_location_phone, free(phone), current == phone.path))
        cards.forEach { add(Location(it.path, R.string.downloads_location_card, free(it), current == it.path)) }
        if (missing) add(Location(current, R.string.downloads_location_card, null, selected = true))
    }
}

data class DownloadSettingsUiState(
    val usedBytes: Long? = null,
    val locations: List<Location> = emptyList(),
    val message: UiText? = null,
)

/** T6: what downloads use, and phone or card for new ones. */
class DownloadSettingsViewModel(
    private val core: CoreGateway,
    private val phone: File,
    private val cards: () -> List<File>,
) : ViewModel() {
    private val _state = MutableStateFlow(DownloadSettingsUiState())
    val state: StateFlow<DownloadSettingsUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.DownloadsChanged || it == CoreEvent.LibraryChanged) load() }
        }
        viewModelScope.launch { load() }
    }

    private suspend fun load() = attempt {
        val used = core.call { downloadSize(null, null) }.toLong()
        val current = core.call { downloadDir() }
        val locations = locationsOf(current, phone, cards()) { dir ->
            // The folder may not exist yet: ask the nearest one that does.
            generateSequence(dir) { it.parentFile }.firstOrNull { it.exists() }?.usableSpace ?: 0
        }
        _state.update { it.copy(usedBytes = used, locations = locations) }
    }

    /** New downloads go to [path]; existing ones stay where they are and keep working. */
    fun choose(path: String) {
        viewModelScope.launch {
            attempt {
                core.call { setDownloadDir(path) }
                hideFromGallery(File(path))
            }
            load()
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private suspend fun attempt(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(message = e.uiText()) }
        }
    }
}
