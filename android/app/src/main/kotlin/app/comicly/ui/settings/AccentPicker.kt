package app.comicly.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.accentPalette
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.theme.ReadyAccents
import app.comicly.ui.theme.accentOf
import app.comicly.ui.theme.isOwnAccent
import app.comicly.ui.theme.swatchOf

private val names = listOf(
    R.string.accent_lime, R.string.accent_teal, R.string.accent_blue, R.string.accent_violet,
    R.string.accent_pink, R.string.accent_red, R.string.accent_orange, R.string.accent_yellow,
)

/** The accent color: eight ready ones and one's own. [accent] is 0xRRGGBB, null for lime. */
@Composable
fun AccentPicker(accent: UInt?, onPick: (UInt?) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val own = isOwnAccent(accent)
    var picking by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
        Text(stringResource(R.string.appearance_accent), style = MaterialTheme.typography.bodyLarge)
        FlowRow(Modifier.fillMaxWidth().padding(top = 4.dp).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ReadyAccents.forEachIndexed { i, ready ->
                val chosen = !own && swatchOf(ready) == swatchOf(accent)
                Swatch(swatchOf(ready), stringResource(names[i]), chosen, Modifier.testTag("accent_$i")) { onPick(ready) }
            }
            // Until there is one of one's own it looks like a place for it.
            Swatch(
                if (own) swatchOf(accent) else colors.surfaceContainerHighest,
                stringResource(R.string.accent_own),
                own,
                Modifier.testTag("accent_own"),
                pencil = if (own) accentOf(accentPalette(accent).onFillDark) else colors.onSurface,
            ) { picking = true }
        }
    }
    if (picking) {
        OwnColorDialog(
            start = swatchOf(accent),
            onDismiss = { picking = false },
            onUse = {
                picking = false
                onPick(it)
            },
        )
    }
}

@Composable
private fun Swatch(color: Color, name: String, chosen: Boolean, modifier: Modifier, pencil: Color? = null, onClick: () -> Unit) {
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .selectable(selected = chosen, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .padding(4.dp)
            .then(if (chosen) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
            .padding(5.dp)
            .clip(CircleShape)
            .background(color),
        contentAlignment = Alignment.Center,
    ) {
        if (pencil != null) Icon(painterResource(R.drawable.ic_edit), contentDescription = null, tint = pencil, modifier = Modifier.size(16.dp))
    }
}

@Composable
private fun OwnColorDialog(start: Color, onDismiss: () -> Unit, onUse: (UInt) -> Unit) {
    val first = FloatArray(3).also { android.graphics.Color.colorToHSV(start.toArgb(), it) }
    var hue by rememberSaveable { mutableFloatStateOf(first[0]) }
    var saturation by rememberSaveable { mutableFloatStateOf(first[1]) }
    var brightness by rememberSaveable { mutableFloatStateOf(first[2]) }
    val rgb = android.graphics.Color.HSVToColor(floatArrayOf(hue, saturation, brightness)).toUInt() and 0xFFFFFFu
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.accent_own)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Box(Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(16.dp)).background(accentOf(rgb)))
                Channel(R.string.accent_hue, hue, 0f..360f) { hue = it }
                Channel(R.string.accent_saturation, saturation, 0f..1f) { saturation = it }
                Channel(R.string.accent_brightness, brightness, 0f..1f) { brightness = it }
            }
        },
        confirmButton = { AccentTextButton(stringResource(R.string.accent_use), { onUse(rgb) }, Modifier.testTag("accent_use")) },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

@Composable
private fun Channel(@StringRes label: Int, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    val name = stringResource(label)
    Text(name, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 12.dp))
    Slider(value = value, onValueChange = onChange, valueRange = range, modifier = Modifier.semantics { contentDescription = name })
}
