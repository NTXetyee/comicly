package app.comicly.ui.upscale

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.BakeFormat
import app.comicly.core.UpscaleModel
import app.comicly.core.UpscaleSettings
import app.comicly.downloads.formatBytes
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.settings.MenuRow
import app.comicly.upscale.UpscaleDevice
import app.comicly.upscale.UpscaleStatus
import java.text.NumberFormat

/** T5 Settings › Upscaling. */
@Composable
fun UpscalingSettingsPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val upscaler = currentUpscaler()
    val vm = viewModel { UpscalingSettingsViewModel(core, upscaler) }
    val state by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refresh() }
    MessageEffect(state.message, vm::messageShown)
    UpscalingSettingsContent(state, onBack, vm::change, vm::clearCache)
}

@Composable
fun UpscalingSettingsContent(
    state: UpscalingUiState,
    onBack: (() -> Unit)?,
    onChange: ((UpscaleSettings) -> UpscaleSettings) -> Unit,
    onClearCache: () -> Unit,
) {
    PageScaffold(title = stringResource(R.string.settings_upscaling), onBack = onBack) {
        val s = state.settings ?: return@PageScaffold
        val status = state.status
        // Nothing here can upscale: say why, and offer no setting that would do nothing.
        if ((status.probe != null || status.stopped) && !status.available) {
            EmptyState(
                icon = R.drawable.ic_wand_stars,
                title = stringResource(R.string.upscale_cant_title),
                text = nothingRunsText(status),
            )
            return@PageScaffold
        }
        DeviceGroup(status)
        ReadingGroup(s, status, onChange)
        BakeGroup(s, status, onChange)
        StorageGroup(s, state.cacheBytes, onChange, onClearCache)
    }
}

@Composable
private fun DeviceGroup(status: UpscaleStatus) {
    SettingsGroup(
        header = stringResource(R.string.upscale_this_device),
        footer = stringResource(R.string.upscale_models_note),
    ) {
        val probe = status.probe
        if (probe == null) {
            SettingsRow(
                title = stringResource(R.string.upscale_testing),
                subtitle = stringResource(R.string.upscale_testing_sub),
                leading = { CircularProgressIndicator(Modifier.padding(end = 4.dp), color = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            return@SettingsGroup
        }
        listOf(UpscaleModel.ANIME_VIDEO_V3, UpscaleModel.ANIME4_K).forEach { model ->
            val ms = status.pageMs(model)
            val cpu = model == UpscaleModel.ANIME_VIDEO_V3 && status.device == UpscaleDevice.CPU
            val runs = status.isAvailable(model) && ms != null
            SettingsRow(
                title = if (!runs) {
                    model.displayName
                } else {
                    stringResource(if (cpu) R.string.upscale_path_cpu else R.string.upscale_path_gpu, model.displayName)
                },
                subtitle = if (ms == null || !runs) {
                    unavailableText(status, model)
                } else {
                    val name = probe.gpuName.takeIf { !cpu }
                    if (name == null) {
                        stringResource(R.string.upscale_page_time, pageTime(ms))
                    } else {
                        stringResource(R.string.upscale_page_time_on, name, pageTime(ms))
                    }
                },
            )
        }
    }
}

@Composable
private fun ReadingGroup(s: UpscaleSettings, status: UpscaleStatus, onChange: ((UpscaleSettings) -> UpscaleSettings) -> Unit) {
    SettingsGroup(header = stringResource(R.string.upscale_while_reading_group)) {
        val slow = status.slow(s.model)
        SwitchRow(
            stringResource(R.string.upscale_while_reading),
            subtitle = if (slow != null) slowText(slow) else stringResource(R.string.upscale_while_reading_note),
            checked = s.whileReading,
            onCheckedChange = { on -> onChange { it.copy(whileReading = on) } },
        )
        UpscaleModelRow(s.model, status, onPick = { model -> onChange { it.copy(model = model) } }, description = true)
        UpscaleScaleRow(s.scale.toInt(), onPick = { scale -> onChange { it.copy(scale = scale.toUInt()) } })
        MenuRow(
            title = stringResource(R.string.upscale_ahead),
            value = s.pagesAhead.toString(),
            options = (0..10).map { it.toString() },
            onSelect = { value -> onChange { it.copy(pagesAhead = value.toUInt()) } },
        )
        val format = NumberFormat.getIntegerInstance()
        val noLimit = stringResource(R.string.upscale_no_limit)
        val skips = listOf(2000, 4000, 8000).map { stringResource(R.string.upscale_pixels, format.format(it)) to it } + (noLimit to 0)
        val skip = s.skipTallerThan.toInt()
        MenuRow(
            title = stringResource(R.string.upscale_skip),
            subtitle = stringResource(R.string.upscale_skip_note),
            value = skips.firstOrNull { it.second == skip }?.first ?: stringResource(R.string.upscale_pixels, format.format(skip)),
            options = skips.map { it.first },
            onSelect = { picked -> onChange { it.copy(skipTallerThan = skips.first { o -> o.first == picked }.second.toUInt()) } },
        )
    }
}

@Composable
private fun BakeGroup(s: UpscaleSettings, status: UpscaleStatus, onChange: ((UpscaleSettings) -> UpscaleSettings) -> Unit) {
    SettingsGroup(
        header = stringResource(R.string.upscale_bake_group),
        footer = stringResource(R.string.upscale_bake_hint).takeIf { status.slow(s.model) != null },
    ) {
        val webp = stringResource(R.string.upscale_format_webp)
        val png = stringResource(R.string.upscale_format_png)
        MenuRow(
            title = stringResource(R.string.upscale_format),
            subtitle = stringResource(R.string.upscale_format_note),
            value = if (s.bakeFormat == BakeFormat.PNG) png else webp,
            options = listOf(webp, png),
            onSelect = { picked -> onChange { it.copy(bakeFormat = if (picked == png) BakeFormat.PNG else BakeFormat.WEBP_LOSSLESS) } },
        )
        SwitchRow(
            stringResource(R.string.upscale_charging),
            checked = s.onlyWhileCharging,
            onCheckedChange = { on -> onChange { it.copy(onlyWhileCharging = on) } },
        )
        SwitchRow(
            stringResource(R.string.upscale_saver),
            checked = s.pauseInBatterySaver,
            onCheckedChange = { on -> onChange { it.copy(pauseInBatterySaver = on) } },
        )
    }
}

@Composable
private fun StorageGroup(
    s: UpscaleSettings,
    cacheBytes: Long,
    onChange: ((UpscaleSettings) -> UpscaleSettings) -> Unit,
    onClearCache: () -> Unit,
) {
    SettingsGroup(header = stringResource(R.string.upscale_storage), modifier = Modifier.fillMaxWidth()) {
        val sizes = listOf(
            stringResource(R.string.upscale_cache_mb, 250) to 250,
            stringResource(R.string.upscale_cache_mb, 500) to 500,
            stringResource(R.string.upscale_cache_gb, 1) to 1000,
            stringResource(R.string.upscale_cache_gb, 2) to 2000,
        )
        val limit = s.cacheLimitMb.toInt()
        MenuRow(
            title = stringResource(R.string.upscale_cache_limit),
            subtitle = stringResource(R.string.upscale_cache_limit_note),
            value = sizes.firstOrNull { it.second == limit }?.first ?: stringResource(R.string.upscale_cache_mb, limit),
            options = sizes.map { it.first },
            onSelect = { picked -> onChange { it.copy(cacheLimitMb = sizes.first { o -> o.first == picked }.second.toUInt()) } },
        )
        SettingsRow(
            title = stringResource(R.string.upscale_cache_clear),
            subtitle = if (cacheBytes == 0L) {
                stringResource(R.string.upscale_cache_empty)
            } else {
                stringResource(R.string.upscale_cache_used, formatBytes(cacheBytes))
            },
            enabled = cacheBytes > 0,
            onClick = onClearCache,
        )
    }
}
