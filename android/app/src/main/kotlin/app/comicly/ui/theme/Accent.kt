package app.comicly.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.comicly.core.accentPalette

/** 0xRRGGBB as the core keeps it. */
fun accentOf(rgb: UInt): Color = Color(0xFF000000 or rgb.toLong())

private const val LIME = 0x9FC131u

/** The ready accent colors; null is lime, which the app comes with. */
val ReadyAccents: List<UInt?> = listOf(null, 0x22A699u, 0x3E8EF7u, 0x8B6CF0u, 0xE85D9Eu, 0xE5484Du, 0xF2803Au, 0xE8B931u)

/** What a ready one looks like as a swatch. */
fun swatchOf(accent: UInt?): Color = accentOf(accent ?: LIME)

/** True for an accent that isn't among [ReadyAccents]. */
fun isOwnAccent(accent: UInt?): Boolean = accent != LIME && accent !in ReadyAccents

/** The theme's colors with another accent. Lime's were chosen by hand; these come from the core's readable shades. */
internal class Accent private constructor(private val rgb: UInt, private val dark: Boolean) {
    private val shades = accentPalette(rgb)
    private val fill = accentOf(if (dark) shades.fillDark else shades.fillLight)
    private val onFill = accentOf(if (dark) shades.onFillDark else shades.onFillLight)
    private val text = accentOf(if (dark) shades.textDark else shades.textLight)

    fun scheme(base: ColorScheme): ColorScheme {
        val strong = if (dark) Color.White else Color.Black
        val container = lerp(base.surfaceContainerHigh, fill, if (dark) 0.35f else 0.4f)
        val quiet = lerp(base.surfaceContainerHigh, fill, if (dark) 0.18f else 0.15f)
        return base.copy(
            primary = fill,
            onPrimary = onFill,
            primaryContainer = container,
            onPrimaryContainer = lerp(text, strong, 0.75f),
            inversePrimary = accentOf(if (dark) shades.textLight else shades.textDark),
            secondary = lerp(base.onSurfaceVariant, text, 0.3f),
            secondaryContainer = quiet,
            onSecondaryContainer = lerp(text, strong, 0.8f),
            surfaceTint = fill,
        )
    }

    fun extras(base: ComiclyColors): ComiclyColors = base.copy(
        accentText = text,
        unread = fill,
        onUnread = onFill,
        reader = base.reader.copy(accentOnDark = accentOf(shades.textDark), accentOnLight = accentOf(shades.textLight)),
    )

    companion object {
        /** Null for lime. */
        fun of(accent: UInt?, dark: Boolean): Accent? = accent?.takeIf { it != LIME }?.let { Accent(it, dark) }
    }
}
