package app.comicly.ui.reader

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.ReadingMode
import app.comicly.core.TitleReadingMode
import app.comicly.files.OwnPages
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.chapterName
import app.comicly.ui.common.displayName
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.upscale.ReaderUpscaleSection
import kotlinx.coroutines.launch

@StringRes
fun ReadingMode.label(): Int = when (this) {
    ReadingMode.RIGHT_TO_LEFT -> R.string.reader_mode_rtl
    ReadingMode.LEFT_TO_RIGHT -> R.string.reader_mode_ltr
    ReadingMode.VERTICAL -> R.string.reader_mode_vertical
    ReadingMode.WEBTOON -> R.string.reader_mode_strip
}

private data class ModeTile(val title: TitleReadingMode, val mode: ReadingMode, @param:DrawableRes val icon: Int)

private val modeTiles = listOf(
    ModeTile(TitleReadingMode.RIGHT_TO_LEFT, ReadingMode.RIGHT_TO_LEFT, R.drawable.ic_auto_stories),
    ModeTile(TitleReadingMode.LEFT_TO_RIGHT, ReadingMode.LEFT_TO_RIGHT, R.drawable.ic_menu_book),
    ModeTile(TitleReadingMode.VERTICAL, ReadingMode.VERTICAL, R.drawable.ic_view_agenda),
    ModeTile(TitleReadingMode.WEBTOON, ReadingMode.WEBTOON, R.drawable.ic_swipe_vertical),
)

@Composable
private fun SheetTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleLarge,
    modifier = Modifier
        .padding(start = 24.dp, end = 24.dp, bottom = 12.dp)
        .semantics { heading() },
)

/** Opens half way, so the page stays in view; a drag opens it fully. */
@Composable
private fun rememberSheet() = rememberBottomSheetState(
    SheetValue.Hidden,
    setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded),
)

/** R3: this title's reading mode, and the settings every title shares. */
@Composable
fun ReaderSettingsSheet(state: ReaderState, vm: ReaderViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberSheet()) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            SheetTitle(stringResource(R.string.reader_settings))
            SettingsGroup(header = stringResource(R.string.reader_mode_title)) { ModePicker(state, vm::setTitleMode) }
            ReaderUpscaleSection(state.upscale, vm::setUpscale)
            val settings = state.settings ?: return@Column
            val context = LocalContext.current
            SettingsGroup(header = stringResource(R.string.reader_display)) {
                if (state.mode.isPaged) {
                    LayoutRow(settings, vm::changeSettings)
                    ScalingRow(settings, vm::changeSettings)
                }
                if (state.mode != ReadingMode.WEBTOON) CropRow(settings, vm::changeSettings)
                BackgroundRow(settings, vm::changeSettings)
                // Vertical always has gaps: that is what tells it from long strip.
                if (state.mode == ReadingMode.WEBTOON) GapsRow(settings, vm::changeSettings)
            }
            SettingsGroup(header = stringResource(R.string.reader_controls), footer = stringResource(R.string.reader_every_title)) {
                if (state.mode.isPaged) TapRows(settings, vm::changeSettings)
                VolumeKeysRow(context)
                HideBarsRow(settings, vm::changeSettings)
                KeepScreenOnRow(settings, vm::changeSettings)
            }
        }
    }
}

@Composable
private fun ModePicker(state: ReaderState, onPick: (TitleReadingMode) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(12.dp).selectableGroup()) {
        // Two by two with large text, so the names keep their letters together.
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            maxItemsInEachRow = if (LocalDensity.current.fontScale > 1.3f) 2 else 4,
        ) {
            modeTiles.forEach { tile ->
                val picked = state.titleMode == tile.title
                val content = if (picked) colors.onPrimary else colors.onSurface
                Column(
                    Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (picked) colors.primary else colors.surfaceContainerHigh)
                        .selectable(selected = picked, role = Role.RadioButton) { onPick(tile.title) }
                        .heightIn(min = 84.dp)
                        .padding(horizontal = 4.dp, vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(painterResource(tile.icon), contentDescription = null, tint = content)
                    Spacer(Modifier.height(6.dp))
                    Text(stringResource(tile.mode.label()), color = content, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                }
            }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val others = listOf(TitleReadingMode.DEFAULT to R.string.reader_mode_default, TitleReadingMode.AUTOMATIC to R.string.reader_mode_automatic)
            others.forEach { (mode, label) ->
                FilterChip(selected = state.titleMode == mode, onClick = { onPick(mode) }, label = { Text(stringResource(label)) })
            }
            // What Default or Automatic comes down to for this title.
            if (others.any { it.first == state.titleMode }) {
                Text(stringResource(state.mode.label()), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** R4: the title's chapters, opened at the one being read. */
@Composable
fun ChaptersSheet(state: ReaderState, vm: ReaderViewModel, onDismiss: () -> Unit) {
    val sheet = rememberSheet()
    val scope = rememberCoroutineScope()
    val rows by produceState(state.chapters.map { ReaderChapterRow(it, null, downloaded = false, upscaled = 0) }) { value = vm.chapterRows() }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (rows.indexOfFirst { it.chapter.key == state.chapter?.key } - 2).coerceAtLeast(0))
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        SheetTitle(stringResource(R.string.reader_chapters))
        LazyColumn(state = list) {
            itemsIndexed(rows, key = { index, row -> "$index ${row.chapter.key}" }) { _, row ->
                ChapterLine(row, current = row.chapter.key == state.chapter?.key) {
                    vm.goTo(row.chapter)
                    scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
                }
            }
        }
    }
}

@Composable
private fun ChapterLine(row: ReaderChapterRow, current: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val progress = row.progress
    val note = when {
        current -> stringResource(R.string.reader_current)
        progress == null || progress.read || progress.page == 0u -> null
        else -> progress.pageCount?.let { stringResource(R.string.reader_page_of, progress.page.toInt() + 1, it.toInt()) }
            ?: stringResource(R.string.reader_page, progress.page.toInt() + 1)
    }
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (current) colors.secondaryContainer else colors.surfaceContainerLow)
            .clickable(enabled = !row.chapter.locked, role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp, vertical = 8.dp)
            // Read chapters are dimmed, like on the title page.
            .alpha(if (!current && (progress?.read == true || row.chapter.locked)) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(chapterName(row.chapter), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = if (current) ComiclyTheme.colors.accentText else colors.onSurfaceVariant)
        }
        when {
            row.chapter.locked -> Icon(painterResource(R.drawable.ic_lock), stringResource(R.string.chapter_locked), Modifier.size(20.dp))
            row.upscaled > 0 -> Icon(painterResource(R.drawable.ic_wand_stars), stringResource(R.string.reader_mark_upscaled, row.upscaled), Modifier.size(20.dp))
            row.downloaded -> Icon(painterResource(R.drawable.ic_download_done), stringResource(R.string.reader_mark_downloaded), Modifier.size(20.dp))
        }
    }
}

/** R7: what can be done with one page. */
@Composable
fun PageMenu(page: Int, state: ReaderState, vm: ReaderViewModel, onCompare: () -> Unit, onDismiss: () -> Unit) {
    val load = vm.store.load(page) as? PageLoad.Ready
    LaunchedEffect(load == null) { if (load == null) onDismiss() }
    if (load == null) return
    val show = LocalShowMessage.current
    val name = listOf(state.mangaTitle, state.chapter?.displayName(LocalResources.current).orEmpty(), "%03d".format(page + 1)).filter { it.isNotEmpty() }.joinToString(" - ")
    val export = rememberPageExport(load.file, name, show, onDone = onDismiss)
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            stringResource(R.string.reader_page, page + 1),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp).semantics { heading() },
        )
        HorizontalDivider()
        MenuLine(R.drawable.ic_save_alt, stringResource(R.string.reader_save), export::save)
        MenuLine(R.drawable.ic_share, stringResource(R.string.reader_share), export::share)
        MenuLine(R.drawable.ic_content_copy, stringResource(R.string.reader_copy), export::copy)
        if (vm.store.isUpscaled(page)) {
            MenuLine(R.drawable.ic_compare, stringResource(R.string.upscale_compare)) {
                onDismiss()
                onCompare()
            }
        }
        // A downloaded page, or one of the reader's own files, has nowhere to load again from.
        if (state.pages.getOrNull(page)?.url?.let { !it.startsWith("file:") && !OwnPages.has(it) } == true) {
            MenuLine(R.drawable.ic_refresh, stringResource(R.string.reader_reload)) {
                onDismiss()
                vm.store.reload(page)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun MenuLine(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 24.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}
