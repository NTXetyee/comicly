package app.comicly.ui.title

import android.content.ActivityNotFoundException
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppNavigator
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.LocalWidthClass
import app.comicly.ui.ReaderRequest
import app.comicly.ui.WidthClass
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.migration.ChangeSourceSheet
import app.comicly.ui.nav.TabNavigator
import app.comicly.ui.tracking.TrackingSheet
import app.comicly.ui.tracking.tracking
import app.comicly.ui.upscale.rememberUpscaleOffer
import kotlinx.coroutines.launch

/** M1–M5 title page. */
@Composable
fun TitleScreen(sourceId: String, key: String, navigator: TabNavigator) {
    val core = LocalCoreGateway.current
    val calls = tracking().calls
    val vm: TitleViewModel = viewModel(key = "title-$sourceId-$key") { TitleViewModel(core, sourceId, key, calls = calls) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    val app = LocalAppNavigator.current
    val showMessage = LocalShowMessage.current
    val uriHandler = LocalUriHandler.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val noBrowser = stringResource(R.string.about_no_browser)
    val noSaver = stringResource(R.string.export_no_picker)
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    // Hooks for the sheets: ChangeSourceSheet(titleId, onDismiss, onMoved) and TrackingSheet(titleId, onDismiss).
    // The id is held: the move takes the title out from under this page before the sheet reports it.
    var changingSource by rememberSaveable { mutableStateOf<Long?>(null) }
    var showTracking by rememberSaveable { mutableStateOf(false) }
    // The chapters to write, kept while the save dialog is open.
    var exportKeys by rememberSaveable { mutableStateOf(emptyList<String>()) }

    val createDocument = rememberLauncherForActivityResult(CreateExportDocument()) { uri ->
        if (uri != null) {
            vm.export(exportKeys, context.applicationContext.destination(uri), context.cacheDir)
        }
    }
    fun export(keys: List<String>) {
        scope.launch {
            val name = vm.exportName(keys) ?: return@launch
            exportKeys = ArrayList(keys)
            try {
                createDocument.launch(name)
            } catch (_: ActivityNotFoundException) {
                showMessage(noSaver)
            }
        }
    }

    BackHandler(enabled = state.selecting, onBack = vm::clearSelection)

    TitlePage(
        state = state,
        upscale = rememberUpscaleOffer(),
        wide = LocalWidthClass.current == WidthClass.Expanded,
        actions = TitleActions(
            back = navigator::back,
            retry = vm::load,
            browse = { app.openTab(Destination.Browse) },
            library = vm::onLibraryButton,
            openWeb = { url -> runCatching { uriHandler.openUri(url) }.onFailure { showMessage(noBrowser) } },
            resume = { app.openReader(ReaderRequest(sourceId, key)) },
            markCompleted = vm::markCompleted,
            open = { row -> app.openReader(ReaderRequest(sourceId, key, row.key)) },
            toggle = vm::toggle,
            selectAll = vm::selectAll,
            clearSelection = vm::clearSelection,
            download = vm::downloadSelected,
            downloadUpscaled = vm::downloadUpscaledSelected,
            downloadUnreadUpscaled = vm::downloadUnreadUpscaled,
            deleteDownload = vm::deleteSelectedDownloads,
            markRead = vm::markSelected,
            markPrevious = vm::markPreviousRead,
            export = ::export,
            downloadUnread = vm::downloadUnread,
            downloadAll = vm::downloadAll,
            changeSource = { changingSource = state.titleId },
            remove = { confirmRemove = true },
            tracking = { showTracking = true },
        ),
    )

    if (state.pickingFolders) {
        FolderPicker(
            folders = state.folders,
            initial = state.titleFolders,
            inLibrary = state.inLibrary,
            onConfirm = vm::confirmFolders,
            onDismiss = vm::dismissPicker,
        )
    }
    if (confirmRemove) {
        RemoveDialog(
            title = state.title,
            onRemove = {
                confirmRemove = false
                vm.removeFromLibrary()
            },
            onDismiss = { confirmRemove = false },
        )
    }
    changingSource?.let { id ->
        ChangeSourceSheet(
            titleId = id,
            onDismiss = { changingSource = null },
            onMoved = { newSource, newKey ->
                changingSource = null
                // The same title at its new place, instead of this page.
                navigator.back()
                navigator.openTitle(newSource, newKey)
            },
        )
    }
    val trackedId = state.titleId
    if (showTracking && trackedId != null) {
        TrackingSheet(trackedId, onDismiss = {
            showTracking = false
            vm.reloadTracking()
        })
    }
    state.export?.let { ExportDialog(it, onCancel = vm::cancelExport, onClose = vm::dismissExport) }
}

/** One chapter is a .cbz, several a .zip of them; the save dialog must be told which. */
internal class CreateExportDocument : ActivityResultContracts.CreateDocument(CBZ) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).setType(mimeOf(input))

    companion object {
        const val CBZ = "application/vnd.comicbook+zip"
        fun mimeOf(name: String) = if (name.endsWith(".zip", ignoreCase = true)) "application/zip" else CBZ
    }
}

private fun Context.destination(uri: Uri): ExportDestination {
    val resolver: ContentResolver = contentResolver
    return ExportDestination(
        name = runCatching { resolver.placeOf(uri) }.getOrNull() ?: uri.lastPathSegment.orEmpty(),
        open = { resolver.openOutputStream(uri, "wt") ?: throw java.io.IOException() },
        discard = { DocumentsContract.deleteDocument(resolver, uri) },
    )
}

/** "Documents/Comics/Name.cbz" on the device's storage, else just the file name. */
private fun ContentResolver.placeOf(uri: Uri): String? {
    if (uri.authority == "com.android.externalstorage.documents") {
        DocumentsContract.getDocumentId(uri).substringAfter(':', "").takeIf { it.isNotEmpty() }?.let { return it }
    }
    return query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}
