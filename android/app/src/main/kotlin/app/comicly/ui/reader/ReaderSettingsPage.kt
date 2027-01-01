package app.comicly.ui.reader

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.PageLayout
import app.comicly.core.PageScaling
import app.comicly.core.ReaderBackground
import app.comicly.core.ReadingMode
import app.comicly.core.TapZones
import app.comicly.data.DevicePrefs
import app.comicly.ui.LocalAppearance
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.settings.MenuRow

private typealias Change = ((AppSettings) -> AppSettings) -> Unit

/** T4 Settings › Reader: what every title starts from. The reader's own sheet changes the same values. */
@Composable
fun ReaderSettingsPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val vm = LocalAppearance.current ?: viewModel { AppearanceViewModel(core) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    PageScaffold(title = stringResource(R.string.settings_reader), onBack = onBack) {
        val s = settings ?: return@PageScaffold
        val change: Change = vm::update
        SettingsGroup(header = stringResource(R.string.reader_defaults), footer = stringResource(R.string.reader_mode_auto_note)) {
            val modes = listOf(null, ReadingMode.RIGHT_TO_LEFT, ReadingMode.LEFT_TO_RIGHT, ReadingMode.VERTICAL, ReadingMode.WEBTOON)
            Choice(R.string.reader_mode, s.readerDefaultMode, modes, { it?.label() ?: R.string.reader_mode_auto }) { mode ->
                change { it.copy(readerDefaultMode = mode) }
            }
            LayoutRow(s, change)
            ScalingRow(s, change)
            CropRow(s, change)
            BackgroundRow(s, change)
            GapsRow(s, change)
        }
        SettingsGroup(header = stringResource(R.string.reader_controls)) {
            TapRows(s, change)
            VolumeKeysRow(LocalContext.current)
            HideBarsRow(s, change)
            KeepScreenOnRow(s, change)
        }
        SettingsGroup(header = stringResource(R.string.reader_pages)) {
            MenuRow(
                title = stringResource(R.string.reader_preload),
                value = s.readerPreloadPages.toString(),
                options = (0..10).map { it.toString() },
                onSelect = { value -> change { it.copy(readerPreloadPages = value.toUByte()) } },
            )
            SwitchRow(
                stringResource(R.string.reader_ask_completed),
                subtitle = stringResource(R.string.reader_ask_completed_sub),
                checked = s.readerAskMarkCompleted,
                onCheckedChange = { on -> change { it.copy(readerAskMarkCompleted = on) } },
            )
        }
    }
}

@Composable
private fun <T> Choice(title: Int, value: T, options: List<T>, label: (T) -> Int, subtitle: String? = null, onPick: (T) -> Unit) {
    val names = options.map { stringResource(label(it)) }
    MenuRow(
        title = stringResource(title),
        subtitle = subtitle,
        value = names[options.indexOf(value).coerceAtLeast(0)],
        options = names,
        onSelect = { onPick(options[names.indexOf(it)]) },
    )
}

@Composable
internal fun LayoutRow(s: AppSettings, change: Change) = Choice(
    R.string.reader_layout,
    s.readerPageLayout,
    PageLayout.entries,
    {
        when (it) {
            PageLayout.AUTO -> R.string.reader_layout_auto
            PageLayout.SINGLE -> R.string.reader_layout_single
            PageLayout.DOUBLE -> R.string.reader_layout_double
        }
    },
    subtitle = if (s.readerPageLayout == PageLayout.AUTO) stringResource(R.string.reader_layout_auto_note) else null,
) { value -> change { it.copy(readerPageLayout = value) } }

@Composable
internal fun ScalingRow(s: AppSettings, change: Change) = Choice(
    R.string.reader_scaling,
    s.readerScaling,
    PageScaling.entries,
    {
        when (it) {
            PageScaling.FIT_SCREEN -> R.string.reader_scaling_screen
            PageScaling.FIT_WIDTH -> R.string.reader_scaling_width
            PageScaling.FIT_HEIGHT -> R.string.reader_scaling_height
            PageScaling.ORIGINAL -> R.string.reader_scaling_original
        }
    },
) { value -> change { it.copy(readerScaling = value) } }

@Composable
internal fun BackgroundRow(s: AppSettings, change: Change) = Choice(
    R.string.reader_background,
    s.readerBackground,
    ReaderBackground.entries,
    {
        when (it) {
            ReaderBackground.BLACK -> R.string.reader_background_black
            ReaderBackground.GRAY -> R.string.reader_background_gray
            ReaderBackground.WHITE -> R.string.reader_background_white
        }
    },
) { value -> change { it.copy(readerBackground = value) } }

@Composable
internal fun CropRow(s: AppSettings, change: Change) = SwitchRow(
    stringResource(R.string.reader_crop),
    subtitle = stringResource(R.string.reader_crop_sub),
    checked = s.readerCropBorders,
    onCheckedChange = { on -> change { it.copy(readerCropBorders = on) } },
)

@Composable
internal fun GapsRow(s: AppSettings, change: Change) =
    SwitchRow(stringResource(R.string.reader_gaps), checked = s.readerStripGaps, onCheckedChange = { on -> change { it.copy(readerStripGaps = on) } })

/**
 * Windows also has halves (left half back, right half forward); on a touch screen that leaves no
 * way to show the bars, so it counts as the sides here.
 */
@Composable
internal fun TapRows(s: AppSettings, change: Change) {
    val on = s.readerTapZones != TapZones.OFF
    SwitchRow(
        stringResource(R.string.reader_tap_edges),
        checked = on,
        onCheckedChange = { value -> change { it.copy(readerTapZones = if (value) TapZones.EDGES else TapZones.OFF) } },
    )
    if (on) {
        SwitchRow(stringResource(R.string.reader_tap_swap), checked = s.readerInvertTapZones, onCheckedChange = { value -> change { it.copy(readerInvertTapZones = value) } })
    }
}

/** Kept on this device: the core's settings are the same on every platform. */
@Composable
internal fun VolumeKeysRow(context: Context) {
    var on by remember { mutableStateOf(DevicePrefs.volumeKeysTurnPages(context)) }
    SwitchRow(
        stringResource(R.string.reader_volume_keys),
        checked = on,
        onCheckedChange = {
            on = it
            DevicePrefs.setVolumeKeysTurnPages(context, it)
        },
    )
}

@Composable
internal fun HideBarsRow(s: AppSettings, change: Change) =
    SwitchRow(stringResource(R.string.reader_hide_bars), checked = s.readerHideBars, onCheckedChange = { on -> change { it.copy(readerHideBars = on) } })

@Composable
internal fun KeepScreenOnRow(s: AppSettings, change: Change) =
    SwitchRow(stringResource(R.string.reader_keep_on), checked = s.readerKeepScreenOn, onCheckedChange = { on -> change { it.copy(readerKeepScreenOn = on) } })
