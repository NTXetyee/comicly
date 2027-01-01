package app.comicly.ui.reader

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.Chapter
import app.comicly.core.ReaderBackground
import app.comicly.ui.common.chapterName
import app.comicly.ui.theme.ComiclyTheme
import kotlinx.coroutines.delay

/** The page surround (Settings › Reader › Background) and what is written on it. */
@Immutable
data class Surround(val color: Color, val text: Color, val accent: Color)

@Composable
fun surroundOf(background: ReaderBackground?): Surround {
    val colors = ComiclyTheme.colors.reader
    return when (background) {
        ReaderBackground.WHITE -> Surround(colors.white, colors.onLight, colors.accentOnLight)
        ReaderBackground.GRAY -> Surround(colors.gray, colors.onDark, colors.accentOnDark)
        else -> Surround(colors.black, colors.onDark, colors.accentOnDark)
    }
}

/** An area of a page in decoded strips, top to bottom; null where one isn't decoded yet. */
@Immutable
data class Pieces(val rows: List<IntRect>, val bitmaps: List<ImageBitmap?>) {
    val complete: Boolean get() = bitmaps.none { it == null }
}

/**
 * The decoded pieces of an [area] of a loaded page that is drawn [drawnWidth] wide. A sharper
 * decode, or the upscaled page, takes the place of what is shown once it is complete.
 */
@Composable
fun rememberPieces(store: PageStore, page: Int, area: IntRect, drawnWidth: Float, onFailed: () -> Unit): State<Pieces> {
    val image = store.image(page)
    val whole = store.size(page)?.width ?: area.width
    val sample = image?.let { sampleFor(it.size, drawnWidth * whole / area.width) } ?: 1
    val scale = image?.let { (it.size.width / whole).coerceAtLeast(1) } ?: 1
    val rows = remember(area, scale) { tileRows(area, scale) }
    fun IntRect.inImage() = IntRect(left * scale, top * scale, right * scale, bottom * scale)
    val first = remember(page) { Pieces(rows, rows.map { row -> image?.let { store.cached(page, it, row.inImage(), sample) } }) }
    return produceState(first, page, area, image, sample) {
        if (image == null) return@produceState
        var next = Pieces(rows, rows.map { store.cached(page, image, it.inImage(), sample) })
        // Nothing whole to keep on screen: strips show up as they come.
        val gradually = !value.complete
        if (gradually || next.complete) value = next
        rows.forEachIndexed { i, row ->
            if (next.bitmaps[i] != null) return@forEachIndexed
            val piece = store.decode(page, image, row.inImage(), sample)
            if (piece == null) {
                if (!store.dropUpscaled(page, image)) onFailed()
                return@produceState
            }
            next = next.copy(bitmaps = next.bitmaps.toMutableList().also { it[i] = piece })
            if (gradually || next.complete) value = next
        }
    }
}

/** Holds a page's place until it is loaded. The spinner waits a moment, so quick pages don't flicker. */
@Composable
fun PageWaiting(page: Int, surround: Surround, modifier: Modifier = Modifier) {
    var slow by remember(page) { mutableStateOf(false) }
    LaunchedEffect(page) {
        delay(300)
        slow = true
    }
    Column(modifier.testTag("page_waiting"), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (slow) {
            CircularProgressIndicator(Modifier.size(36.dp), color = surround.accent)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.reader_page, page + 1), color = surround.text.copy(alpha = 0.7f), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
fun PageFailed(surround: Surround, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(R.drawable.ic_broken_image), contentDescription = null, tint = surround.text.copy(alpha = 0.7f), modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.reader_page_failed), color = surround.text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        OutlinedButton(onClick = onRetry, colors = ButtonDefaults.outlinedButtonColors(contentColor = surround.accent)) { Text(stringResource(R.string.retry)) }
    }
}

/** A page of text (author's notes, novels' chapters). */
@Composable
fun TextPage(text: String, surround: Surround, modifier: Modifier = Modifier) {
    Text(
        text,
        color = surround.text,
        style = MaterialTheme.typography.bodyLarge,
        modifier = modifier
            .widthIn(max = 640.dp)
            .padding(horizontal = 24.dp, vertical = 32.dp),
    )
}

/** What the end-of-chapter page says about the next chapter. */
data class NextChapter(val chapter: Chapter, val downloaded: Boolean, val upscaled: Int)

/** R5: after the last page. The next chapter, or that there is none yet. */
@Composable
fun ChapterEnd(finished: Chapter, next: NextChapter?, surround: Surround, onContinue: () -> Unit, onReturn: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        EndLine(stringResource(R.string.reader_finished), chapterName(finished), surround)
        HorizontalDivider(Modifier.padding(vertical = 28.dp).widthIn(max = 72.dp), color = surround.text.copy(alpha = 0.25f))
        if (next == null) {
            Text(stringResource(R.string.reader_latest), color = surround.text, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onReturn) { Text(stringResource(R.string.reader_return)) }
        } else {
            EndLine(stringResource(R.string.reader_next), chapterName(next.chapter), surround)
            if (next.downloaded || next.upscaled > 0) {
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (next.downloaded) EndMark(R.drawable.ic_download_done, stringResource(R.string.reader_mark_downloaded), surround)
                    if (next.upscaled > 0) EndMark(R.drawable.ic_wand_stars, stringResource(R.string.reader_mark_upscaled, next.upscaled), surround)
                }
            }
            Spacer(Modifier.height(24.dp))
            Button(onClick = onContinue) {
                Icon(painterResource(R.drawable.ic_arrow_forward), contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.reader_continue))
            }
            Text(
                stringResource(R.string.reader_keep_swiping),
                color = surround.text.copy(alpha = 0.6f),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 12.dp),
            )
        }
    }
}

@Composable
private fun EndLine(label: String, chapter: String, surround: Surround) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = surround.accent, style = MaterialTheme.typography.titleSmall)
        Text(chapter, color = surround.text, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun EndMark(icon: Int, label: String, surround: Surround) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), contentDescription = null, tint = surround.text.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
        Text(label, color = surround.text.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 6.dp))
    }
}
