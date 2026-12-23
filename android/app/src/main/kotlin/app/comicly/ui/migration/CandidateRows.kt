package app.comicly.ui.migration

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.languageName
import app.comicly.ui.theme.ComiclyTheme
import kotlin.math.floor

/** "Source · English · 97% match · in library". */
@Composable
internal fun Candidate.detail(): String = listOfNotNull(
    sourceName,
    language?.let { languageName(it) },
    // Rounded down: 100% is only for the very same name.
    stringResource(R.string.migration_match, floor(match.score * 100 + 1e-6).toInt()),
    match.inLibrary?.let { stringResource(R.string.migration_in_library) },
).joinToString(" · ")

@Composable
internal fun SmallCover(sourceId: String, url: String?) {
    CoverImage(sourceId, url, Modifier.size(width = 40.dp, height = 58.dp).clip(RoundedCornerShape(6.dp)))
}

/** One title that can be moved to: a radio row. */
@Composable
internal fun CandidateRow(
    candidate: Candidate,
    selected: Boolean,
    enabled: Boolean,
    showChapters: Boolean = true,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) colors.secondaryContainer else colors.surfaceContainer)
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onSelect)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SmallCover(candidate.match.sourceId, candidate.match.coverUrl)
        Column(Modifier.weight(1f)) {
            val secondary = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant
            Text(candidate.match.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(candidate.detail(), style = MaterialTheme.typography.bodyMedium, color = secondary)
            // The line is there from the start, so nothing moves when the count arrives.
            val count = candidate.chapters
            if (showChapters) Text(
                when {
                    count != null -> pluralStringResource(R.plurals.migration_chapters, count, count)
                    candidate.countFailed -> stringResource(R.string.migration_count_failed)
                    else -> stringResource(R.string.migration_counting)
                },
                style = MaterialTheme.typography.bodySmall,
                color = secondary,
            )
        }
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = enabled,
            colors = RadioButtonDefaults.colors(selectedColor = ComiclyTheme.colors.accentText),
        )
    }
}
