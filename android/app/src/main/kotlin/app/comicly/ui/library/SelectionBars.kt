package app.comicly.ui.library

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.theme.ComiclyTheme

/** An action of the selection, offered only when it applies. */
data class BarAction(
    @param:DrawableRes val icon: Int,
    val label: String,
    val danger: Boolean = false,
    /** A second line in the overflow menu. */
    val note: String? = null,
    val onClick: () -> Unit,
)

/** "N selected" with close, Select all (while something is left out) and the overflow. */
@Composable
fun SelectionTopBar(count: Int, allSelected: Boolean, onClose: () -> Unit, onSelectAll: () -> Unit, more: List<BarAction> = emptyList()) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    TopAppBar(
        title = { Text(pluralStringResource(R.plurals.selected_count, count, count), modifier = Modifier.semantics { heading() }) },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.select_close)) }
        },
        actions = {
            if (!allSelected) AccentTextButton(stringResource(R.string.select_all), onSelectAll)
            if (more.isNotEmpty()) {
                IconButton(onClick = { menu = true }) {
                    Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.more_options))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    more.forEach { action ->
                        DropdownMenuItem(
                            text = {
                                Column(Modifier.padding(vertical = 4.dp)) {
                                    Text(action.label)
                                    action.note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant) }
                                }
                            },
                            modifier = Modifier.widthIn(max = 280.dp),
                            leadingIcon = { Icon(painterResource(action.icon), contentDescription = null) },
                            onClick = {
                                menu = false
                                action.onClick()
                            },
                        )
                    }
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
    )
}

/** The bottom bar of a selection. Greyed out, with a progress line, while an action runs. */
@Composable
fun SelectionBottomBar(actions: List<BarAction>, working: Boolean) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer) {
        // On tablets nothing else keeps it clear of the system's bar at the bottom.
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))) {
            if (working) LinearProgressIndicator(Modifier.fillMaxWidth(), color = ComiclyTheme.colors.accentText)
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                actions.forEach { action ->
                    val tint = (if (action.danger) colors.error else colors.onSurface).copy(alpha = if (working) 0.38f else 1f)
                    Column(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 64.dp)
                            .clickable(enabled = !working, role = Role.Button, onClick = action.onClick)
                            .padding(horizontal = 2.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(painterResource(action.icon), contentDescription = null, tint = tint)
                        Text(action.label, style = MaterialTheme.typography.labelMedium, color = tint, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
