package app.comicly.ui.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import app.comicly.ui.theme.ComiclyTheme

/** Pull down to refresh. The content must scroll, also when it is an empty state. */
@Composable
fun PullRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    val state = rememberPullToRefreshState()
    Box(modifier.pullToRefresh(isRefreshing = refreshing, state = state, enabled = enabled, onRefresh = onRefresh)) {
        content()
        PullToRefreshDefaults.Indicator(
            state = state,
            isRefreshing = refreshing,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            color = ComiclyTheme.colors.accentText,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}

/** The pull gesture for TalkBack: a "Refresh" action on [label]'d items. */
fun Modifier.refreshAction(label: String, onRefresh: () -> Unit): Modifier =
    semantics { customActions = listOf(CustomAccessibilityAction(label) { onRefresh(); true }) }
