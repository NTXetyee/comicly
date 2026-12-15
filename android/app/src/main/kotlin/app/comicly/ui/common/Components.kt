package app.comicly.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.comicly.ui.theme.ComiclyTheme

// ---------------------------------------------------------------------------------------------
// Grouped settings list — M3 Expressive "segmented" cards: rows with 2 dp gaps inside a 24 dp
// rounded group, header in accent text, optional footer (md kit: .m-grp / .m-gc / .m-li).

@Composable
fun SettingsGroup(
    header: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
        if (header != null) {
            Text(
                header,
                style = MaterialTheme.typography.titleSmall,
                color = ComiclyTheme.colors.accentText,
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .semantics { heading() },
            )
        }
        Column(
            Modifier.clip(RoundedCornerShape(24.dp)),
            verticalArrangement = Arrangement.spacedBy(2.dp),
            content = content,
        )
        if (footer != null) {
            Text(
                footer,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
            )
        }
    }
}

/** Leading icon in a tonal circle (md kit .m-licon). */
@Composable
fun RowIcon(@DrawableRes res: Int) {
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(res),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    value: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    danger: Boolean = false,
    tint: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val container = if (selected) colors.secondaryContainer else colors.surfaceContainer
    val headline = when {
        danger -> colors.error
        tint -> ComiclyTheme.colors.accentText
        selected -> colors.onSecondaryContainer
        else -> colors.onSurface
    }
    val clickModifier = if (onClick != null) {
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
    } else {
        Modifier
    }
    val alpha = if (enabled) 1f else 0.45f
    Row(
        modifier
            .fillMaxWidth()
            .background(container)
            .then(clickModifier)
            .heightIn(min = if (subtitle != null) 72.dp else 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            leading != null -> leading()
            icon != null -> RowIcon(icon)
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = headline.copy(alpha = alpha))
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.6f),
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (value != null) {
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.6f),
            )
        }
        trailing?.invoke()
    }
}

/** Row whose whole surface toggles a switch; TalkBack reads it as one switch. */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = onCheckedChange != null,
) {
    val toggle = if (onCheckedChange != null) {
        Modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
    } else {
        Modifier
    }
    SettingsRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        enabled = enabled,
        modifier = modifier.then(toggle),
        trailing = { Switch(checked = checked, onCheckedChange = null, enabled = enabled) },
    )
}

// ---------------------------------------------------------------------------------------------

/** Empty state (md kit .m-empty): icon in a tonal circle, title, text, up to three actions. */
@Composable
fun EmptyState(
    @DrawableRes icon: Int,
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    primaryAction: Pair<String, () -> Unit>? = null,
    secondaryAction: Pair<String, () -> Unit>? = null,
    linkAction: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(88.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(20.dp))
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        Spacer(Modifier.height(24.dp))
        val buttonWidth = Modifier.widthIn(min = 220.dp)
        primaryAction?.let { (label, action) ->
            Button(onClick = action, modifier = buttonWidth) { Text(label) }
        }
        secondaryAction?.let { (label, action) ->
            Spacer(Modifier.height(10.dp))
            OutlinedButton(onClick = action, modifier = buttonWidth) { Text(label) }
        }
        linkAction?.let { (label, action) ->
            Spacer(Modifier.height(6.dp))
            AccentTextButton(label, action)
        }
    }
}

/** Text button in accent-text colour (lime is never text on light backgrounds). */
@Composable
fun AccentTextButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.textButtonColors(contentColor = ComiclyTheme.colors.accentText),
    ) { Text(label) }
}

/** Shows a one-off core message (string resource) as a snackbar, then clears it. */
@Composable
fun MessageEffect(@androidx.annotation.StringRes message: Int?, onShown: () -> Unit) {
    val show = app.comicly.ui.LocalShowMessage.current
    val text = message?.let { androidx.compose.ui.res.stringResource(it) }
    androidx.compose.runtime.LaunchedEffect(text) {
        if (text != null) {
            show(text)
            onShown()
        }
    }
}

/** Display name of a source language code ("en" → "English", "multi" → "Multiple languages"). */
@Composable
fun languageName(code: String): String = when (code.lowercase()) {
    "multi" -> androidx.compose.ui.res.stringResource(app.comicly.R.string.lang_multi)
    "" -> androidx.compose.ui.res.stringResource(app.comicly.R.string.lang_unknown)
    else -> {
        val ui = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
        java.util.Locale.forLanguageTag(code).getDisplayName(ui).replaceFirstChar { it.titlecase(ui) }.ifEmpty { code }
    }
}
