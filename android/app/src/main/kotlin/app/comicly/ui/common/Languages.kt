package app.comicly.ui.common

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.TitleLanguages
import app.comicly.data.CoreGateway
import app.comicly.ui.LocalCoreGateway
import java.util.Locale
import java.util.WeakHashMap
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart

/**
 * Which language each title is in. The core says it by source or title; the answer is kept here, so a cover
 * that scrolls in only looks it up.
 */
class LanguageLabels private constructor(private val core: CoreGateway) {
    private data class Known(val sources: Map<String, String> = emptyMap(), val titles: Map<Pair<String, String>, String> = emptyMap())

    private var known by mutableStateOf(Known())

    /** Loads them, and again when sources or titles change. Many changes in a row make one more load. */
    suspend fun keepFresh() {
        core.events
            .filter { it == CoreEvent.SourcesChanged || it == CoreEvent.LibraryChanged }
            .onStart { emit(CoreEvent.SourcesChanged) }
            .conflate()
            .collect {
                try {
                    set(core.call { titleLanguages() })
                } catch (_: CoreException) {
                    // The labels stay as they were.
                }
            }
    }

    private fun set(languages: TitleLanguages) {
        known = Known(languages.sources, languages.titles.associate { (it.sourceId to it.key) to it.lang })
    }

    /** "tr", "multi" for a source with several languages, or null when nothing is known. */
    fun code(sourceId: String, key: String): String? = known.titles[sourceId to key] ?: known.sources[sourceId]

    companion object {
        private val instances = WeakHashMap<CoreGateway, LanguageLabels>()

        @Synchronized
        fun of(core: CoreGateway): LanguageLabels = instances.getOrPut(core) { LanguageLabels(core) }
    }
}

@Composable
private fun languageCode(sourceId: String, key: String): String? = LanguageLabels.of(LocalCoreGateway.current).code(sourceId, key)

/** What TalkBack says after the title: "Turkish". */
@Composable
fun spokenLanguage(sourceId: String, key: String): String? = languageCode(sourceId, key)?.let { languageName(it) }

/** The language of a title as a small badge, "TR". Nothing when it isn't known. */
@Composable
fun LanguageBadge(sourceId: String, key: String, modifier: Modifier = Modifier) {
    val code = languageCode(sourceId, key) ?: return
    val colors = MaterialTheme.colorScheme
    val name = languageName(code)
    Text(
        if (code == "multi") stringResource(R.string.lang_multi_short) else code.uppercase(Locale.ROOT),
        style = MaterialTheme.typography.labelSmall,
        color = colors.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surfaceContainerHighest)
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .clearAndSetSemantics { contentDescription = name },
    )
}

/** The second line of a row, with the title's language before it. */
@Composable
fun LanguageLine(sourceId: String, key: String, modifier: Modifier = Modifier, text: @Composable () -> Unit) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        LanguageBadge(sourceId, key)
        text()
    }
}
