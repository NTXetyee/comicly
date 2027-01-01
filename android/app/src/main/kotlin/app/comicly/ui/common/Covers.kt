package app.comicly.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.comicly.core.CoverTitle
import app.comicly.data.SourceImages
import app.comicly.ui.theme.ComiclyTheme
import coil3.compose.AsyncImage
import coil3.network.NetworkHeaders
import coil3.network.httpHeaders
import coil3.request.ImageRequest
import coil3.request.crossfade

/** A cover image loaded with the source's request headers ([SourceImages]). Never tinted. */
@Composable
fun CoverImage(sourceId: String, url: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val request = remember(sourceId, url) {
        url?.let {
            ImageRequest.Builder(context)
                .data(it)
                .httpHeaders(NetworkHeaders.Builder().set(SourceImages.SOURCE, sourceId).build())
                .crossfade(true)
                .build()
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
        if (request != null) {
            AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** Badge on a cover (unread count in lime, others tonal). */
data class CoverBadge(val text: String, val accent: Boolean)

/**
 * Cover card (design 6.4): 2:3, 12 dp radius, badges top-left, title on the cover, below it or
 * hidden. TalkBack reads [description] ("Title, 12 unread, downloaded").
 */
@Composable
fun CoverCard(
    sourceId: String,
    title: String,
    coverUrl: String?,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    coverTitle: CoverTitle = CoverTitle.BELOW,
    badges: List<CoverBadge> = emptyList(),
    /** The title's key: with it, the cover shows its language. */
    mangaKey: String? = null,
) {
    val shape = RoundedCornerShape(12.dp)
    val extra = ComiclyTheme.colors
    Column(
        modifier
            .clickable(onClick = onClick)
            .clearAndSetSemantics {
                contentDescription = description
                role = Role.Button
                onClick { onClick(); true }
            },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f)
                .clip(shape),
        ) {
            CoverImage(sourceId, coverUrl, Modifier.fillMaxSize())
            if (badges.isNotEmpty() || mangaKey != null) {
                FlowRow(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    badges.forEach { badge ->
                        Text(
                            badge.text,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (badge.accent) extra.onUnread else MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (badge.accent) extra.unread else MaterialTheme.colorScheme.secondaryContainer)
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    if (mangaKey != null) LanguageBadge(sourceId, mangaKey)
                }
            }
            if (coverTitle == CoverTitle.ON_COVER) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(Brush.verticalGradient(listOf(Color.Transparent, extra.coverScrim)))
                        .padding(start = 8.dp, end = 8.dp, top = 24.dp, bottom = 8.dp),
                ) {
                    Text(
                        title,
                        style = MaterialTheme.typography.labelLarge,
                        color = extra.onCover,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (coverTitle == CoverTitle.BELOW) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
