package app.comicly.ui.common

import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalResources
import android.content.res.Resources
import app.comicly.R
import app.comicly.core.CoreException
import app.comicly.data.ChallengeGate
import app.comicly.data.refusedAfterCheck
import app.comicly.data.userMessageRes
import app.comicly.ui.LocalShowMessage
import java.util.Locale

/** Text a ViewModel hands to a screen: a string resource, or words that came from the core. */
sealed interface UiText {
    data class Res(@param:StringRes val id: Int, val args: List<Any> = emptyList()) : UiText
    data class Plural(@param:PluralsRes val id: Int, val count: Int, val args: List<Any> = listOf(count)) : UiText
    data class Plain(val text: String) : UiText

    /** A message of the core's, which writes English. */
    data class Core(val message: String) : UiText

    fun resolve(resources: Resources): String = when (this) {
        is Res -> resources.getString(id, *args.toTypedArray())
        is Plural -> resources.getQuantityString(id, count, *args.toTypedArray())
        is Plain -> text
        is Core -> CoreMessages.translate(resources, message).asSentence()
    }

    companion object {
        fun res(@StringRes id: Int, vararg args: Any): UiText = Res(id, args.toList())
        fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): UiText =
            Plural(id, count, if (args.isEmpty()) listOf(count) else args.toList())
    }
}

@Composable
fun UiText.text(): String = resolve(LocalResources.current)

/** What to tell the user about a failed core call. Tracker and backup errors carry their own words. */
fun Throwable.uiText(): UiText = when (this) {
    is CoreException.Challenge ->
        UiText.res(if (refusedAfterCheck) R.string.error_challenge_refused else R.string.error_challenge_host, ChallengeGate.hostOf(message.orEmpty()))
    is CoreException.Tracker, is CoreException.TrackerSignedOut, is CoreException.Backup, is CoreException.File ->
        message?.takeIf { it.isNotBlank() }?.let { UiText.Core(it) } ?: UiText.res(userMessageRes())
    else -> UiText.res(userMessageRes())
}

/** The core writes its tracker errors as fragments with typewriter apostrophes. */
private fun String.asSentence(): String {
    val text = trim().replace('\'', '’').replaceFirstChar { it.titlecase(Locale.ROOT) }
    return if (text.last().isLetterOrDigit() || text.last() == ')') "$text." else text
}

/** Shows a one-off message as a snackbar, then clears it. */
@Composable
fun MessageEffect(message: UiText?, onShown: () -> Unit) {
    val show = LocalShowMessage.current
    val text = message?.text()
    LaunchedEffect(message) {
        if (text != null) {
            show(text)
            onShown()
        }
    }
}
