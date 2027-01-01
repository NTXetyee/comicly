package app.comicly.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.CoverTitle
import app.comicly.core.LibraryItem
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.LanguageBadge
import app.comicly.ui.common.LanguageLine
import app.comicly.ui.common.spokenLanguage
import app.comicly.ui.theme.ComiclyTheme

/**
 * The mark on a cover: a title without a source first, for it can't be read. Then the tracker's (design 3.2):
 * always for a title removed there; "not on it" only when asked for.
 */
enum class TrackerFlag { NEEDS_SOURCE, REMOVED, NOT_TRACKED }

fun trackerFlag(item: LibraryItem, settings: AppSettings?, signedIn: Boolean): TrackerFlag? = when {
    item.needsSource -> TrackerFlag.NEEDS_SOURCE
    item.trackerRemoved -> TrackerFlag.REMOVED
    signedIn && settings?.badgeTrackerStatus == true && !item.tracked -> TrackerFlag.NOT_TRACKED
    else -> null
}

/** What a cover or row shows and says, per Settings › Library. */
private class Look(val unread: Int, val downloaded: Int, val flag: TrackerFlag?, val flagText: String?, val spoken: String)

@Composable
private fun look(item: LibraryItem, settings: AppSettings?, signedIn: Boolean): Look {
    val unread = if (settings?.badgeUnread != false) item.unreadCount.toInt() else 0
    val downloaded = if (settings?.badgeDownloaded != false) item.downloadedCount.toInt() else 0
    val flag = trackerFlag(item, settings, signedIn)
    val flagText = flag?.let { 
        stringResource(
            when (it) {
                TrackerFlag.NEEDS_SOURCE -> R.string.badge_needs_source
                TrackerFlag.REMOVED -> R.string.badge_tracker_removed
                TrackerFlag.NOT_TRACKED -> R.string.badge_not_tracked
            },
        )
    }
    val spoken = listOfNotNull(
        item.name,
        spokenLanguage(item.sourceId, item.key),
        if (unread > 0) pluralStringResource(R.plurals.badge_unread, unread, unread) else null,
        if (downloaded > 0) pluralStringResource(R.plurals.badge_downloaded_count, downloaded, downloaded) else null,
        flagText,
    ).joinToString(", ")
    return Look(unread, downloaded, flag, flagText, spoken)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Modifier.selectableItem(
    spoken: String,
    selecting: Boolean,
    isSelected: Boolean,
    actions: List<CustomAccessibilityAction>,
    onClick: () -> Unit,
    onSelect: () -> Unit,
): Modifier {
    val selectLabel = stringResource(R.string.select)
    return this
        // A long press starts selecting (with a buzz); while selecting, a tap is enough.
        .combinedClickable(onClick = onClick, onLongClickLabel = selectLabel, onLongClick = onSelect)
        .clearAndSetSemantics {
            contentDescription = spoken
            role = if (selecting) Role.Checkbox else Role.Button
            if (selecting) selected = isSelected
            onClick { onClick(); true }
            onLongClick(selectLabel) { onSelect(); true }
            customActions = actions
        }
}

@Composable
fun LibraryCover(
    item: LibraryItem,
    settings: AppSettings?,
    signedIn: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    actions: List<CustomAccessibilityAction>,
    onClick: () -> Unit,
    onSelect: () -> Unit,
) {
    val look = look(item, settings, signedIn)
    val coverTitle = settings?.coverTitle ?: CoverTitle.ON_COVER
    val shape = RoundedCornerShape(12.dp)
    val colors = MaterialTheme.colorScheme
    val extra = ComiclyTheme.colors
    Column(Modifier.selectableItem(look.spoken, selecting, isSelected, actions, onClick, onSelect)) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape)
                .then(if (isSelected) Modifier.border(3.dp, colors.primary, shape) else Modifier),
        ) {
            CoverImage(item.sourceId, item.coverUrl, Modifier.fillMaxSize())
            if (coverTitle == CoverTitle.ON_COVER) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, extra.coverScrim)))
                        .padding(start = 8.dp, end = 8.dp, top = 24.dp, bottom = 8.dp),
                ) {
                    Text(item.name, style = MaterialTheme.typography.labelLarge, color = extra.onCover, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            // Narrow covers put what doesn't fit on a second line.
            FlowRow(
                Modifier.padding(6.dp).padding(end = if (selecting) 28.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                if (look.unread > 0) Badge(look.unread.toString(), extra.unread, extra.onUnread)
                if (look.downloaded > 0) Badge("↓${look.downloaded}", colors.secondaryContainer, colors.onSecondaryContainer)
                look.flag?.let { FlagBadge(it) }
                LanguageBadge(item.sourceId, item.key)
            }
            if (selecting) SelectionMark(isSelected, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        if (coverTitle == CoverTitle.BELOW) {
            Text(
                item.name,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                // Two lines also for short names, so rows line up.
                minLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

@Composable
fun LibraryRow(
    item: LibraryItem,
    /** Null when the source isn't installed. */
    sourceName: String?,
    settings: AppSettings?,
    signedIn: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    actions: List<CustomAccessibilityAction>,
    onClick: () -> Unit,
    onSelect: () -> Unit,
) {
    val look = look(item, settings, signedIn)
    val colors = MaterialTheme.colorScheme
    val extra = ComiclyTheme.colors
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (isSelected) colors.secondaryContainer else Color.Transparent)
            .selectableItem(listOfNotNull(look.spoken, sourceName).joinToString(", "), selecting, isSelected, actions, onClick, onSelect)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(item.sourceId, item.coverUrl, Modifier.width(46.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(6.dp)))
        Column(Modifier.weight(1f)) {
            Text(item.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            LanguageLine(item.sourceId, item.key) {
                if (sourceName != null) Text(sourceName, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            look.flagText?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (look.flag == TrackerFlag.REMOVED) colors.error else extra.warning,
                )
            }
        }
        if (look.downloaded > 0) Badge("↓${look.downloaded}", colors.secondaryContainer, colors.onSecondaryContainer)
        if (look.unread > 0) Badge(look.unread.toString(), extra.unread, extra.onUnread)
        if (selecting) SelectionMark(isSelected, Modifier)
    }
}

@Composable
private fun Badge(text: String, container: Color, content: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = content,
        maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(container).padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun FlagBadge(flag: TrackerFlag) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.size(22.dp).clip(CircleShape).background(if (flag == TrackerFlag.REMOVED) colors.errorContainer else colors.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(
                when (flag) {
                    TrackerFlag.NEEDS_SOURCE -> R.drawable.ic_cloud_off
                    TrackerFlag.REMOVED -> R.drawable.ic_flag_fill
                    TrackerFlag.NOT_TRACKED -> R.drawable.ic_link_off
                },
            ),
            contentDescription = null,
            tint = if (flag == TrackerFlag.REMOVED) colors.onErrorContainer else ComiclyTheme.colors.warning,
            modifier = Modifier.size(14.dp),
        )
    }
}

/** The tick circle of a selectable cover or row. */
@Composable
fun SelectionMark(selected: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.size(26.dp).clip(CircleShape).background(if (selected) colors.primary else colors.surface.copy(alpha = 0.7f))
            .border(2.dp, if (selected) colors.primary else colors.onSurface, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = colors.onPrimary, modifier = Modifier.size(18.dp))
    }
}
