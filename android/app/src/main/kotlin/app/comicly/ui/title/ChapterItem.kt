package app.comicly.ui.title

import android.text.format.DateFormat
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.DownloadState
import app.comicly.ui.common.displayName
import app.comicly.ui.theme.ComiclyTheme
import java.util.Date

/** One chapter: name, date and group, where it was left; marks for resume and download. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChapterItem(
    row: ChapterRow,
    opens: Boolean,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val accent = ComiclyTheme.colors.accentText
    val context = LocalContext.current
    val resources = LocalResources.current
    val name = remember(row.chapter, resources) { row.chapter.displayName(resources) }
    val date = remember(row.chapter.dateUploaded, context) {
        row.chapter.dateUploaded?.let { DateFormat.getMediumDateFormat(context).format(Date(it * 1000)) }
    }
    val pageCount = row.progress?.pageCount
    val progress = row.pageInProgress?.let { page ->
        if (pageCount != null) stringResource(R.string.chapter_page_of, page, pageCount.toInt()) else stringResource(R.string.chapter_page, page)
    }
    val locked = if (row.locked) stringResource(R.string.chapter_locked) else null
    val upscaled = if (row.upscaled) stringResource(R.string.chapter_upscaled, row.upscaledScale) else null
    val subtitle = buildAnnotatedString {
        append(listOfNotNull(date, row.chapter.scanlators.takeIf { it.isNotEmpty() }?.joinToString(", "), locked, progress).joinToString(" · "))
        if (upscaled != null) {
            if (length > 0) append(" · ")
            withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) { append(upscaled) }
        }
    }
    val read = stringResource(R.string.chapter_read)
    val selectLabel = stringResource(R.string.title_select)
    // Read chapters are dimmed, and so is what can't be opened.
    val dim = if (row.isRead || !opens) Modifier.alpha(0.5f) else Modifier
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
            .combinedClickable(
                role = if (selecting) Role.Checkbox else Role.Button,
                onLongClickLabel = selectLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            )
            .semantics {
                if (selecting) toggleableState = ToggleableState(selected)
                if (row.isRead) stateDescription = read
            }
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selecting) {
            Icon(
                painterResource(if (selected) R.drawable.ic_check_circle_fill else R.drawable.ic_radio_button_unchecked),
                contentDescription = null,
                tint = if (selected) accent else colors.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f).then(dim)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
        }
        if (row.isResume) {
            Icon(
                painterResource(R.drawable.ic_play_arrow_fill),
                contentDescription = stringResource(R.string.chapter_resume_here),
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
        }
        if (row.locked && !row.downloaded) {
            Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
        DownloadMark(row)
    }
}

/** Downloaded, waiting, downloading or failed; nothing for a chapter that is none of these. */
@Composable
private fun DownloadMark(row: ChapterRow) {
    val state = row.queueState
    if (!row.downloaded && state == null) return
    val colors = MaterialTheme.colorScheme
    val accent = ComiclyTheme.colors.accentText
    val text = stringResource(downloadText(row))
    val size = Modifier.size(20.dp)
    when {
        row.downloaded -> Icon(painterResource(R.drawable.ic_download_done), contentDescription = text, tint = accent, modifier = size)
        state == DownloadState.DOWNLOADING -> {
            val described = size.semantics { contentDescription = text }
            val fraction = row.downloadFraction
            if (fraction == null) {
                Icon(painterResource(R.drawable.ic_downloading), contentDescription = text, tint = accent, modifier = size)
            } else {
                CircularProgressIndicator(progress = { fraction }, color = accent, strokeWidth = 2.5.dp, modifier = described)
            }
        }
        state == DownloadState.FAILED -> Icon(painterResource(R.drawable.ic_warning), contentDescription = text, tint = colors.error, modifier = size)
        else -> Icon(
            painterResource(if (state == DownloadState.PAUSED) R.drawable.ic_pause else R.drawable.ic_schedule),
            contentDescription = text,
            tint = colors.onSurfaceVariant,
            modifier = size,
        )
    }
}

internal fun downloadText(row: ChapterRow): Int = when {
    row.queueState == DownloadState.UPSCALING -> R.string.download_upscaling
    row.queueState == DownloadState.WAITING_TO_UPSCALE -> R.string.download_waiting_upscale
    row.queueState == DownloadState.PAUSED && row.downloaded -> R.string.download_upscale_paused
    row.queueState == DownloadState.FAILED && row.downloaded -> R.string.download_upscale_failed
    row.downloaded -> R.string.download_done
    row.queueState == DownloadState.DOWNLOADING -> R.string.download_running
    row.queueState == DownloadState.PAUSED -> R.string.download_paused
    row.queueState == DownloadState.FAILED -> R.string.download_failed
    else -> R.string.download_queued
}
