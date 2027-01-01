package app.comicly.ui.migration

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.core.Folder
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.UiText
import app.comicly.ui.common.text
import app.comicly.ui.common.uiText
import app.comicly.ui.theme.ComiclyTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * "New folder" inside a folder sheet: the folder is made at once and handed to [onCreated], which
 * ticks it. What the core refuses is said under the field.
 */
@Composable
fun NewFolderField(onCreated: (Folder) -> Unit, modifier: Modifier = Modifier) {
    val core = LocalCoreGateway.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<UiText?>(null) }
    var creating by remember { mutableStateOf(false) }
    val create: () -> Unit = {
        if (name.isNotBlank() && !creating) {
            creating = true
            scope.launch {
                try {
                    onCreated(core.createFolder(name.trim()))
                    name = ""
                    error = null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.uiText()
                } finally {
                    creating = false
                }
            }
        }
    }
    val problem = error
    Row(
        modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it
                error = null
            },
            label = { Text(stringResource(R.string.migration_new_folder_name)) },
            singleLine = true,
            isError = problem != null,
            supportingText = problem?.let { { Text(it.text()) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { create() }),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ComiclyTheme.colors.accentText,
                focusedLabelColor = ComiclyTheme.colors.accentText,
                cursorColor = ComiclyTheme.colors.accentText,
            ),
            modifier = Modifier.weight(1f).testTag("new_folder_name"),
        )
        AccentTextButton(stringResource(R.string.create), create, enabled = name.isNotBlank() && !creating)
    }
}
