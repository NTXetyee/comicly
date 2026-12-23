package app.comicly.ui.upscale

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.comicly.core.CoreEvent
import app.comicly.core.UpscaleSettings
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import app.comicly.upscale.UpscaleStatus
import app.comicly.upscale.Upscaler
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class UpscalingUiState(
    val status: UpscaleStatus = UpscaleStatus(),
    val settings: UpscaleSettings? = null,
    val cacheBytes: Long = 0,
    val message: UiText? = null,
)

/** T5: what this device can do, and the core's upscale settings. */
class UpscalingSettingsViewModel(private val core: CoreGateway, private val upscaler: Upscaler) : ViewModel() {
    private val _state = MutableStateFlow(UpscalingUiState(upscaler.status.value))
    val state: StateFlow<UpscalingUiState> = _state.asStateFlow()

    init {
        viewModelScope.launch { upscaler.status.collect { status -> _state.update { it.copy(status = status) } } }
        viewModelScope.launch {
            core.events.collect { if (it == CoreEvent.SettingsChanged) load() }
        }
        // In case the app's own test hasn't run yet.
        upscaler.probeSoon()
        refresh()
    }

    /** The cache grows while reading: asked again each time the page is shown. */
    fun refresh() {
        viewModelScope.launch { load() }
    }

    fun change(change: (UpscaleSettings) -> UpscaleSettings) {
        viewModelScope.launch {
            attempt { core.call { setUpscaleSettings(change(upscaleSettings())) } }
            load()
        }
    }

    fun clearCache() {
        viewModelScope.launch {
            attempt { core.call { clearUpscaleCache() } }
            load()
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }

    private suspend fun load() = attempt {
        val settings = core.call { upscaleSettings() }
        val bytes = core.call { upscaleCacheSize() }.toLong()
        _state.update { it.copy(settings = settings, cacheBytes = bytes) }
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
}
