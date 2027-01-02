package app.comicly.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.comicly.core.Theme

/*
 * Design doc chapter 6.2 (tokens) and the Android kit (md.css). This file is the only place
 * colour literals are allowed; composables read MaterialTheme.colorScheme or ComiclyTheme.colors.
 *
 * Lime #9FC131 is a fill in every theme (primary), with dark text on it. Lime is never text on
 * light backgrounds: accent text uses [ComiclyColors.accentText] (#4C6700 on light).
 * Dynamic colour is deliberately off: the accent is lime, or what was picked in Settings (Accent.kt).
 */
private object Palette {
    val Lime500 = Color(0xFF9FC131)
    val OnLime = Color(0xFF11170A)
    val Lime800 = Color(0xFF3C5008)
    val Lime200 = Color(0xFFD3EE8C)
}

private val DarkScheme = darkColorScheme(
    primary = Palette.Lime500,
    onPrimary = Palette.OnLime,
    primaryContainer = Palette.Lime800,
    onPrimaryContainer = Palette.Lime200,
    inversePrimary = Color(0xFF4C6700),
    secondary = Color(0xFFBFCBAD),
    onSecondary = Color(0xFF2A331F),
    secondaryContainer = Color(0xFF3A4530),
    onSecondaryContainer = Color(0xFFD9E6C6),
    tertiary = Color(0xFF7FD8C4),
    onTertiary = Color(0xFF00382F),
    tertiaryContainer = Color(0xFF1F4F45),
    onTertiaryContainer = Color(0xFFA0F2DE),
    background = Color(0xFF12140F),
    onBackground = Color(0xFFE3E4D9),
    surface = Color(0xFF12140F),
    onSurface = Color(0xFFE3E4D9),
    surfaceVariant = Color(0xFF44483C),
    onSurfaceVariant = Color(0xFFC4C8B6),
    surfaceTint = Palette.Lime500,
    inverseSurface = Color(0xFFE3E4D9),
    inverseOnSurface = Color(0xFF2F312B),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF8E9282),
    outlineVariant = Color(0xFF44483C),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF383A33),
    surfaceDim = Color(0xFF12140F),
    surfaceContainerLowest = Color(0xFF0D0F0A),
    surfaceContainerLow = Color(0xFF1A1C17),
    surfaceContainer = Color(0xFF1E211A),
    surfaceContainerHigh = Color(0xFF292C24),
    surfaceContainerHighest = Color(0xFF34372E),
)

private val TrueBlackScheme = DarkScheme.copy(
    background = Color(0xFF000000),
    surface = Color(0xFF000000),
    surfaceDim = Color(0xFF000000),
    surfaceBright = Color(0xFF262922),
    secondaryContainer = Color(0xFF2E3726),
    outlineVariant = Color(0xFF3A3D33),
    surfaceContainerLowest = Color(0xFF000000),
    surfaceContainerLow = Color(0xFF0E100C),
    surfaceContainer = Color(0xFF141612),
    surfaceContainerHigh = Color(0xFF1C1E19),
    surfaceContainerHighest = Color(0xFF262922),
)

private val LightScheme = lightColorScheme(
    primary = Palette.Lime500,
    onPrimary = Palette.OnLime,
    primaryContainer = Color(0xFFCCEB7C),
    onPrimaryContainer = Color(0xFF151F00),
    inversePrimary = Color(0xFFA9CC3F),
    secondary = Color(0xFF586249),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDE8C8),
    onSecondaryContainer = Color(0xFF171E0C),
    tertiary = Color(0xFF006B5B),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFA0F2DE),
    onTertiaryContainer = Color(0xFF00201A),
    background = Color(0xFFFAFAF1),
    onBackground = Color(0xFF1A1C16),
    surface = Color(0xFFFAFAF1),
    onSurface = Color(0xFF1A1C16),
    surfaceVariant = Color(0xFFE1E4D4),
    onSurfaceVariant = Color(0xFF44483C),
    surfaceTint = Palette.Lime500,
    inverseSurface = Color(0xFF2F312B),
    inverseOnSurface = Color(0xFFF1F2E7),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFF75796A),
    outlineVariant = Color(0xFFC5C8B8),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFAFAF1),
    surfaceDim = Color(0xFFDADBD1),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF4F5EB),
    surfaceContainer = Color(0xFFEEEFE5),
    surfaceContainerHigh = Color(0xFFE8E9DF),
    surfaceContainerHighest = Color(0xFFE3E4D9),
)

/** Comicly tokens that Material 3 has no role for. */
@Immutable
data class ComiclyColors(
    /** Accent-coloured text and icons (selected tab, group headers, links). */
    val accentText: Color,
    /** Unread badge fill (lime) and its text. */
    val unread: Color,
    val onUnread: Color,
    val warning: Color,
    val upscaled: Color,
    /** Shade behind titles drawn on covers: at the bottom, and where the text starts. Then the text on it (covers are never themed). */
    val coverScrim: Color,
    val coverScrimText: Color,
    val onCover: Color,
    /** Settings › Reader › Background: the page surround and text on it, the same in every theme. */
    val reader: ReaderColors = ReaderColors(),
    val isDark: Boolean,
)

@Immutable
data class ReaderColors(
    val black: Color = Color(0xFF000000),
    val gray: Color = Color(0xFF2A2A2A),
    val white: Color = Color(0xFFFFFFFF),
    val onDark: Color = Color(0xFFE3E4D9),
    val onLight: Color = Color(0xFF1A1C16),
    val accentOnDark: Color = Color(0xFFA9CC3F),
    val accentOnLight: Color = Color(0xFF4C6700),
)

private val DarkExtras = ComiclyColors(
    accentText = Color(0xFFA9CC3F),
    unread = Palette.Lime500,
    onUnread = Palette.OnLime,
    warning = Color(0xFFF2B33D),
    upscaled = Color(0xFF7FD8C4),
    coverScrim = Color(0xD9000000),
    coverScrimText = Color(0x99000000),
    onCover = Color(0xFFFFFFFF),
    isDark = true,
)
private val LightExtras = DarkExtras.copy(accentText = Color(0xFF4C6700), warning = Color(0xFF8A5A00), upscaled = Color(0xFF006B5B), isDark = false)

private val LocalComiclyColors = staticCompositionLocalOf { DarkExtras }

/** Resolved theme choice, shared with MainActivity for the system bar icons. */
@Composable
fun Theme.isDark(): Boolean = when (this) {
    Theme.SYSTEM -> isSystemInDarkTheme()
    Theme.LIGHT -> false
    Theme.DARK -> true
}

internal fun colorSchemeFor(dark: Boolean, trueBlack: Boolean): ColorScheme = when {
    !dark -> LightScheme
    trueBlack -> TrueBlackScheme
    else -> DarkScheme
}

@Composable
fun ComiclyTheme(
    theme: Theme = Theme.SYSTEM,
    trueBlack: Boolean = false,
    /** 0xRRGGBB; null is lime. */
    accent: UInt? = null,
    content: @Composable () -> Unit,
) {
    val dark = theme.isDark()
    val own = remember(accent, dark) { Accent.of(accent, dark) }
    val extras = if (dark) DarkExtras else LightExtras
    val base = colorSchemeFor(dark, trueBlack)
    val scheme = remember(own, base) { own?.scheme(base) ?: base }
    CompositionLocalProvider(LocalComiclyColors provides remember(own, extras) { own?.extras(extras) ?: extras }) {
        MaterialTheme(
            colorScheme = scheme,
            typography = ComiclyTypography,
            content = content,
        )
    }
}

object ComiclyTheme {
    val colors: ComiclyColors
        @Composable @ReadOnlyComposable get() = LocalComiclyColors.current
}
