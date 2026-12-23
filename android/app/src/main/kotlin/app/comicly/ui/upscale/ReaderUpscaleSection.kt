package app.comicly.ui.upscale

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.comicly.R
import app.comicly.core.TitleUpscale
import app.comicly.core.UpscaleModel
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.reader.ReaderUpscale
import app.comicly.upscale.UpscaleDevice

/** R3 "Upscaling": this title's own choice. Not shown where nothing can upscale. */
@Composable
fun ReaderUpscaleSection(upscale: ReaderUpscale, onChange: (TitleUpscale) -> Unit) {
    val choice = upscale.choice ?: return
    val status = upscale.status
    val model = upscale.model ?: return
    SettingsGroup(
        header = stringResource(R.string.upscale_reader_group),
        footer = if (upscale.chapterScale > 0) stringResource(R.string.upscale_reader_baked, upscale.chapterScale) else null,
    ) {
        val slow = status.slow(choice.model)
        val cpu = model == UpscaleModel.ANIME_VIDEO_V3 && status.device == UpscaleDevice.CPU
        SwitchRow(
            stringResource(R.string.upscale_reader_switch),
            subtitle = if (slow != null) {
                slowText(slow)
            } else {
                stringResource(
                    when {
                        !choice.on -> if (cpu) R.string.upscale_reader_runs_cpu else R.string.upscale_reader_runs_gpu
                        else -> if (cpu) R.string.upscale_reader_running_cpu else R.string.upscale_reader_running_gpu
                    },
                )
            },
            checked = choice.on,
            onCheckedChange = { onChange(choice.copy(on = it)) },
        )
        UpscaleModelRow(choice.model, status, onPick = { onChange(choice.copy(model = it)) }, enabled = choice.on)
        UpscaleScaleRow(choice.scale.toInt(), onPick = { onChange(choice.copy(scale = it.toUInt())) }, enabled = choice.on)
    }
}
