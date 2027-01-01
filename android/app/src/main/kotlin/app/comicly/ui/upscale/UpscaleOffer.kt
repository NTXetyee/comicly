package app.comicly.ui.upscale

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.core.CoreEvent
import app.comicly.core.UpscaleSettings
import app.comicly.ui.LocalCoreGateway
import kotlinx.coroutines.flow.filter

/** What "Download upscaled" in a menu would do; [warning] when it is slow on this device. */
data class UpscaleOffer(val scale: Int, val warning: String? = null)

/** Null when nothing here can upscale: the menus then don't offer it. */
@Composable
fun rememberUpscaleOffer(): UpscaleOffer? {
    val core = LocalCoreGateway.current
    val status by currentUpscaler().status.collectAsStateWithLifecycle()
    val settings by produceState<UpscaleSettings?>(null, core) {
        suspend fun load() {
            runCatching { core.call { upscaleSettings() } }.onSuccess { value = it }
        }
        load()
        core.events.filter { it == CoreEvent.SettingsChanged }.collect { load() }
    }
    val s = settings ?: return null
    if (!status.available) return null
    return UpscaleOffer(s.scale.toInt(), status.slow(s.model)?.let { slowText(it) })
}
