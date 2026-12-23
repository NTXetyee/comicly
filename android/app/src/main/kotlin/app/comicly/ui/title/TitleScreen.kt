package app.comicly.ui.title

import android.text.format.DateFormat
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.Chapter
import app.comicly.core.Folder
import app.comicly.core.MangaDetails
import app.comicly.core.MangaStatus
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.ReaderRequest
import app.comicly.ui.common.CoverImage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.nav.TabNavigator
import java.util.Date

/** M1 title page: details, chapters (read state arrives in M2), add to library. */
@Composable
fun TitleScreen(sourceId: String, key: String, navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val vm: TitleViewModel = viewModel(key = "title-$sourceId-$key") { TitleViewModel(core, sourceId, key) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    val app = LocalAppNavigator.current
    val uriHandler = LocalUriHandler.current
    val colors = MaterialTheme.colorScheme

    Scaffold(
        containerColor = colors.surface,
        topBar = {
            TopAppBar(
                title = { Text(state.details?.title.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = navigator::back) {
                        Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                    }
                },
                actions = {
                    state.details?.url?.let { url ->
                        IconButton(onClick = { runCatching { uriHandler.openUri(url) } }) {
                            Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = stringResource(R.string.title_open_web))
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
            )
        },
    ) { padding ->
        val details = state.details
        when {
            details == null && state.error != null -> Box(Modifier.fillMaxSize().padding(padding)) {
                EmptyState(
                    icon = R.drawable.ic_collections_bookmark,
                    title = stringResource(R.string.source_error_title),
                    text = stringResource(state.error!!),
                    primaryAction = stringResource(R.string.retry) to vm::load,
                )
            }
            details == null -> Box(Modifier.fillMaxSize().padding(padding))
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = padding) {
                item(key = "header") { Header(details, state.titleId != null, state.busy, vm::onLibraryButton) }
                item(key = "chapters-head") {
                    Text(
                        stringResource(R.string.title_chapters, state.chapters.size),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
                    )
                }
                items(state.chapters) { chapter ->
                    ChapterRow(chapter) { app.openReader(ReaderRequest(sourceId, key, chapter.key)) }
                    HorizontalDivider(color = colors.outlineVariant, modifier = Modifier.padding(start = 16.dp))
                }
            }
        }
    }

    if (state.pickingFolders) {
        FolderPicker(
            folders = state.folders,
            initial = state.titleFolders,
            inLibrary = state.titleId != null,
            onConfirm = vm::confirmFolders,
            onRemove = vm::removeFromLibrary,
            onDismiss = vm::dismissPicker,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Header(details: MangaDetails, inLibrary: Boolean, busy: Boolean, onLibrary: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CoverImage(
                details.sourceId,
                details.coverUrl,
                Modifier.width(120.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp)),
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(details.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                val people = (details.authors + details.artists).distinct()
                if (people.isNotEmpty()) {
                    Text(people.joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(statusLabel(details.status), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        val label = stringResource(if (inLibrary) R.string.title_in_library else R.string.title_add_to_library)
        val icon = if (inLibrary) R.drawable.ic_bookmark_added else R.drawable.ic_bookmark_add
        val modifier = Modifier.fillMaxWidth().testTag("library_button")
        if (inLibrary) {
            FilledTonalButton(onClick = onLibrary, enabled = !busy, modifier = modifier) {
                Icon(painterResource(icon), contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
        } else {
            Button(onClick = onLibrary, enabled = !busy, modifier = modifier) {
                Icon(painterResource(icon), contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(label)
            }
        }
        details.description?.takeIf { it.isNotBlank() }?.let { text ->
            Spacer(Modifier.height(16.dp))
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = if (expanded) Int.MAX_VALUE else 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .animateContentSize()
                    .clickable(onClickLabel = stringResource(if (expanded) R.string.title_less else R.string.title_more)) { expanded = !expanded },
            )
        }
        if (details.tags.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                details.tags.forEach { tag -> AssistChip(onClick = {}, label = { Text(tag) }) }
            }
        }
    }
}

@Composable
private fun statusLabel(status: MangaStatus): String = stringResource(
    when (status) {
        MangaStatus.ONGOING -> R.string.status_ongoing
        MangaStatus.COMPLETED -> R.string.status_completed
        MangaStatus.CANCELLED -> R.string.status_cancelled
        MangaStatus.HIATUS -> R.string.status_hiatus
        MangaStatus.UNKNOWN -> R.string.status_unknown
    },
)

@Composable
private fun ChapterRow(chapter: Chapter, onClick: () -> Unit) {
    val context = LocalContext.current
    val number = chapter.number?.let { if (it % 1f == 0f) it.toInt().toString() else it.toString() }
    val title = when {
        number != null && !chapter.title.isNullOrBlank() -> stringResource(R.string.chapter_numbered_titled, number, chapter.title!!)
        number != null -> stringResource(R.string.chapter_numbered, number)
        else -> chapter.title ?: chapter.key
    }
    val date = chapter.dateUploaded?.let { DateFormat.getMediumDateFormat(context).format(Date(it * 1000)) }
    val sub = listOfNotNull(date, chapter.scanlators.takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString(" · ")
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            if (chapter.locked) {
                Icon(painterResource(R.drawable.ic_lock), contentDescription = stringResource(R.string.chapter_locked), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Folder picker sheet (M5): choose folders, then Add / Save. "Remove from library" when in it. */
@Composable
private fun FolderPicker(
    folders: List<Folder>,
    initial: Set<Long>,
    inLibrary: Boolean,
    onConfirm: (Set<Long>) -> Unit,
    onRemove: () -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember(initial) { mutableStateOf(initial) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 24.dp)) {
            Text(
                stringResource(if (inLibrary) R.string.title_edit_folders else R.string.title_pick_folders),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.title_pick_folders_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                folders.forEach { folder ->
                    val checked = folder.id in picked
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = checked, role = Role.Checkbox) { on -> picked = if (on) picked + folder.id else picked - folder.id }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = null,
                            colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary, checkmarkColor = MaterialTheme.colorScheme.onPrimary),
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(folder.name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
            Button(
                onClick = { onConfirm(picked) },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("folder_confirm"),
            ) { Text(stringResource(if (inLibrary) R.string.save else R.string.title_add)) }
            if (inLibrary) {
                TextButton(onClick = onRemove, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.title_remove), color = MaterialTheme.colorScheme.error)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
