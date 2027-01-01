package app.comicly.ui.tracking

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.comicly.R
import app.comicly.core.Tracker
import app.comicly.tracking.usesPassword
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.displayName
import app.comicly.ui.common.text
import app.comicly.ui.common.uiText
import app.comicly.ui.theme.ComiclyTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Signs in to a tracker the way it wants to be: on its own page in the browser, or with a name and
 * password in a dialog. Every screen that connects a tracker uses this; [onSignedIn] is called when
 * the account is there. Closing the browser or the dialog says nothing.
 */
@Composable
fun rememberTrackerSignIn(onSignedIn: (Tracker) -> Unit = {}): (Tracker) -> Unit {
    val tracking = tracking()
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val show = LocalShowMessage.current
    val noBrowser = stringResource(R.string.signin_no_browser)
    val state by tracking.signIns.state.collectAsStateWithLifecycle()
    var passwordFor by rememberSaveable { mutableStateOf<Tracker?>(null) }
    val signedIn by rememberUpdatedState(onSignedIn)

    LaunchedEffect(state.done) {
        val tracker = state.done ?: return@LaunchedEffect
        tracking.signIns.consume()
        passwordFor = null
        signedIn(tracker)
    }

    passwordFor?.let { tracker ->
        PasswordDialog(
            tracker = tracker,
            busy = state.busy == tracker,
            error = state.error.takeIf { state.failed == tracker }?.text(),
            onSignIn = { user, password -> tracking.signIns.password(tracker, user, password) },
            onDismiss = {
                passwordFor = null
                tracking.signIns.dismiss()
            },
        )
    }

    val failed = state.failed
    if (failed != null && !failed.usesPassword) {
        AlertDialog(
            onDismissRequest = tracking.signIns::consume,
            title = { Text(stringResource(R.string.signin_failed_title, failed.displayName)) },
            text = { state.error?.let { Text(it.text()) } },
            confirmButton = { AccentTextButton(stringResource(R.string.tracking_ok), tracking.signIns::consume) },
        )
    }

    return remember(tracking, context, resources, show, noBrowser) {
        { tracker ->
            tracking.signIns.consume()
            if (tracker.usesPassword) {
                passwordFor = tracker
            } else {
                scope.launch {
                    try {
                        val url = tracking.calls.signInUrl(tracker)
                        tracking.signIns.redirects.expect(tracker)
                        openBrowser(context, url)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: ActivityNotFoundException) {
                        show(noBrowser)
                    } catch (e: Exception) {
                        show(e.uiText().resolve(resources))
                    }
                }
            }
        }
    }
}

/** A Custom Tab; a browser without them opens the page the ordinary way. */
private fun openBrowser(context: Context, url: String) = CustomTabsIntent.Builder().build().launchUrl(context, url.toUri())

/** What's typed into the sign-in dialog. It is never written to saved state and goes with the dialog. */
internal class PasswordEntry {
    var user by mutableStateOf("")
    var password by mutableStateOf("")

    val ready: Boolean get() = user.isNotBlank() && password.isNotEmpty()

    /** The user's name is trimmed; the password is sent as typed. */
    fun submit(busy: Boolean, onSignIn: (user: String, password: String) -> Unit) {
        if (ready && !busy) onSignIn(user.trim(), password)
    }
}

@Composable
internal fun rememberPasswordEntry(): PasswordEntry = remember { PasswordEntry() }

@Composable
internal fun PasswordDialog(
    tracker: Tracker,
    busy: Boolean,
    error: String?,
    onSignIn: (user: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val entry = rememberPasswordEntry()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.signin_title, tracker.displayName)) },
        text = { PasswordFields(tracker, entry, busy, error) { entry.submit(busy, onSignIn) } },
        confirmButton = {
            AccentTextButton(
                stringResource(if (busy) R.string.tracking_signing_in else R.string.signin_button),
                { entry.submit(busy, onSignIn) },
                enabled = entry.ready && !busy,
                modifier = Modifier.testTag("signin_submit"),
            )
        },
        dismissButton = { AccentTextButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** Apart from the dialog so tests can drive it: under Robolectric a text field in a window never idles. */
@Composable
internal fun PasswordFields(tracker: Tracker, entry: PasswordEntry, busy: Boolean, error: String?, onDone: () -> Unit) {
    val email = tracker == Tracker.KITSU
    var shown by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val accent = ComiclyTheme.colors.accentText
    val colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = accent, focusedLabelColor = accent, cursorColor = accent)
    LaunchedEffect(error) { if (error != null) entry.password = "" }

    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = entry.user,
            onValueChange = { entry.user = it },
            enabled = !busy,
            singleLine = true,
            label = { Text(stringResource(if (email) R.string.signin_email else R.string.signin_username)) },
            placeholder = { Text(stringResource(if (email) R.string.signin_email_hint else R.string.signin_username_hint)) },
            keyboardOptions = KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = if (email) KeyboardType.Email else KeyboardType.Text,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(onNext = { focus.moveFocus(FocusDirection.Down) }),
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("signin_user")
                .semantics { contentType = if (email) ContentType.EmailAddress else ContentType.Username },
        )
        OutlinedTextField(
            value = entry.password,
            onValueChange = { entry.password = it },
            enabled = !busy,
            singleLine = true,
            isError = error != null,
            label = { Text(stringResource(R.string.signin_password)) },
            visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            trailingIcon = {
                IconButton(onClick = { shown = !shown }) {
                    Icon(
                        painterResource(if (shown) R.drawable.ic_visibility_off else R.drawable.ic_visibility),
                        contentDescription = stringResource(if (shown) R.string.signin_hide_password else R.string.signin_show_password),
                    )
                }
            },
            colors = colors,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("signin_password")
                .semantics { contentType = ContentType.Password },
        )
        if (error != null) {
            Text(
                error,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
            )
        }
        Text(
            stringResource(R.string.signin_note, tracker.displayName),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = accent)
    }
}
