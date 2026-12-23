package app.comicly.ui.upscale

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import app.comicly.upscale.Upscaler

/** Tests put an upscaler here that needs no GPU. */
val LocalUpscaler = staticCompositionLocalOf<Upscaler?> { null }

/** The app's upscaler. */
@Composable
fun currentUpscaler(): Upscaler {
    val context = LocalContext.current
    return LocalUpscaler.current ?: remember(context) { Upscaler.of(context) }
}
