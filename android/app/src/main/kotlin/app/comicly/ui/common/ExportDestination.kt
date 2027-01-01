package app.comicly.ui.common

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import app.comicly.R
import java.io.IOException
import java.io.OutputStream

/** The document the user picked in the save dialog: a new, empty one, or a file of theirs to replace. */
class ExportDestination(
    /** Where it is, in words for the user. */
    val name: String,
    private val openStream: () -> OutputStream,
    private val delete: () -> Unit,
    holdsSomething: () -> Boolean = { false },
) {
    private val replaces by lazy(holdsSomething)
    private var opened = false

    /** Empties the document and writes to it. */
    fun open(): OutputStream {
        replaces
        return openStream().also { opened = true }
    }

    /** After a failure or a cancel: removes the document, but never a file of the user's that is still whole. */
    fun discard() {
        if (opened || !replaces) delete()
    }
}

fun Context.exportDestination(uri: Uri): ExportDestination {
    val resolver: ContentResolver = contentResolver
    return ExportDestination(
        name = runCatching { resolver.placeOf(uri) }.getOrNull()?.let {
            // Saved from the picker's Downloads list, only the file's name is known.
            if (uri.authority == "com.android.providers.downloads.documents") "${getString(R.string.nav_downloads)}/$it" else it
        } ?: uri.lastPathSegment.orEmpty(),
        openStream = { resolver.openOutputStream(uri, "wt") ?: throw IOException() },
        delete = { DocumentsContract.deleteDocument(resolver, uri) },
        // When nobody can tell, an empty file left behind is better than a lost one.
        holdsSomething = { runCatching { resolver.holdsSomething(uri) }.getOrDefault(true) },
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

private fun ContentResolver.holdsSomething(uri: Uri): Boolean {
    val size = query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
        if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
    }
    return if (size != null) size > 0 else openInputStream(uri)?.use { it.read() >= 0 } ?: true
}
