package app.comicly.ui.onboarding

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.UpscaleModel
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.RowIcon
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.upscale.UpscalingSettingsViewModel
import app.comicly.ui.upscale.currentUpscaler
import app.comicly.ui.upscale.displayName
import app.comicly.ui.upscale.nothingRunsText
import app.comicly.ui.upscale.pageTime
import app.comicly.ui.upscale.slowText
import app.comicly.upscale.UpscaleDevice

/** O6 Upscaling: what this device can do, and the switch. */
@Composable
fun UpscalingStep() {
    val core = LocalCoreGateway.current
    val upscaler = currentUpscaler()
    val vm = viewModel(key = "onboarding_upscaling") { UpscalingSettingsViewModel(core, upscaler) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)

    val status = state.status
    // Where nothing runs the header says so, and there is nothing else to show.
    if ((status.probe != null || status.stopped) && !status.available) {
        StepHeader(stringResource(R.string.upscale_cant_title), nothingRunsText(status) + " " + stringResource(R.string.upscale_ob_off))
        return
    }
    StepHeader(stringResource(R.string.upscale_ob_title), stringResource(R.string.upscale_ob_text))
    val settings = state.settings ?: return
    val model = status.resolve(settings.model)
    val ms = model?.let(status::pageMs)
    SettingsGroup {
        val live = Modifier.testTag("onboarding_upscale_device").semantics { liveRegion = LiveRegionMode.Polite }
        when {
            status.probe == null && !status.stopped -> SettingsRow(
                title = stringResource(R.string.upscale_testing),
                subtitle = stringResource(R.string.upscale_testing_sub),
                leading = { CircularProgressIndicator(color = MaterialTheme.colorScheme.primary) },
                modifier = live,
            )
            model != null && ms != null -> {
                val cpu = model == UpscaleModel.ANIME_VIDEO_V3 && status.device == UpscaleDevice.CPU
                SettingsRow(
                    title = stringResource(if (cpu) R.string.upscale_ob_on_cpu else R.string.upscale_ob_found_gpu),
                    subtitle = stringResource(R.string.upscale_page_time_on, model.displayName, pageTime(ms)),
                    leading = { RowIcon(R.drawable.ic_memory) },
                    modifier = live,
                )
            }
        }
    }
    // Only once it is known to work here.
    if (model != null) {
        SettingsGroup {
            val slow = status.slow(settings.model)
            val hint = stringResource(R.string.upscale_ob_hint)
            SwitchRow(
                stringResource(R.string.upscale_while_reading),
                subtitle = if (slow != null) slowText(slow) + " " + hint else hint,
                checked = settings.whileReading,
                onCheckedChange = { on -> vm.change { it.copy(whileReading = on) } },
            )
        }
    }
}
