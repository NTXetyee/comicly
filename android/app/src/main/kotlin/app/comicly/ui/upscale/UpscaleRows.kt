package app.comicly.ui.upscale

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.UpscaleModel
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.settings.MenuRow
import app.comicly.upscale.UpscaleStatus

/**
 * The one "Model" choice (decision 32), showing the model that runs. A model this device can't run
 * is greyed out in the menu and says why. [description] adds what the model is under the title.
 */
@Composable
fun UpscaleModelRow(
    chosen: UpscaleModel,
    status: UpscaleStatus,
    onPick: (UpscaleModel) -> Unit,
    description: Boolean = false,
    enabled: Boolean = true,
) {
    val title = stringResource(R.string.upscale_model)
    if (status.probe == null) {
        SettingsRow(title = title, value = stringResource(R.string.upscale_testing_value), enabled = false)
        return
    }
    val runs = status.resolve(chosen) ?: chosen
    var about: String? = null
    if (description) {
        val what = stringResource(if (runs == UpscaleModel.ANIME4_K) R.string.upscale_model_anime4k else R.string.upscale_model_video)
        about = if (runs == chosen) what else stringResource(R.string.upscale_model_instead, what, chosen.displayName)
    }
    var open by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Box {
        SettingsRow(
            title = title,
            subtitle = about,
            enabled = enabled,
            onClick = { open = true },
            trailing = {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .border(1.dp, colors.outlineVariant, RoundedCornerShape(8.dp))
                        .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
                        .alpha(if (enabled) 1f else 0.45f),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(runs.displayName, style = MaterialTheme.typography.bodyMedium)
                    Icon(painterResource(R.drawable.ic_arrow_drop_down), contentDescription = null)
                }
            },
            modifier = Modifier.semantics { contentDescription = listOfNotNull(title, runs.displayName, about).joinToString(", ") },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.align(Alignment.TopEnd)) {
            UpscaleModel.entries.sortedBy { it != UpscaleModel.ANIME_VIDEO_V3 }.forEach { model ->
                val available = status.isAvailable(model)
                DropdownMenuItem(
                    text = {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(model.displayName)
                            if (!available) Text(unavailableText(status, model), style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    enabled = available,
                    onClick = {
                        open = false
                        onPick(model)
                    },
                    trailingIcon = if (model == runs) {
                        { Icon(painterResource(R.drawable.ic_check), contentDescription = null) }
                    } else {
                        null
                    },
                    modifier = Modifier.semantics { selected = model == runs },
                )
            }
        }
    }
}

@Composable
fun UpscaleScaleRow(scale: Int, onPick: (Int) -> Unit, enabled: Boolean = true) {
    val names = listOf(2, 3, 4).map { stringResource(R.string.upscale_scale_value, it) }
    MenuRow(
        title = stringResource(R.string.upscale_scale),
        value = stringResource(R.string.upscale_scale_value, scale),
        options = names,
        onSelect = { onPick(names.indexOf(it) + 2) },
        enabled = enabled,
    )
}
