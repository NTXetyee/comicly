package app.comicly.files

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.content.IntentCompat
import app.comicly.core.AddFilesResult
import app.comicly.core.CoreEvent
import app.comicly.core.ownFilesSource
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.io.File
import java.io.InputStream
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The source id of titles made of the reader's own files. */
val OWN_FILES: String by lazy { ownFilesSource() }

/** A picked file: its name, its size when it is known, and what is in it. */
class PickedFile(val name: String, val size: Long?, val open: () -> InputStream)

data class OwnFilesState(
    /** Files are being copied and read. */
    val busy: Boolean = false,
    /** What became of the last ones, until the app has shown it. */
    val result: AddFilesResult? = null,
    val error: UiText? = null,
)

/**
 * "Your files": CBZ, ZIP, EPUB and PDF in the library. The core groups and reads them by their path, and
 * Android only lends an app what the user picks, so Comicly keeps a copy of its own. The copy goes when its
 * title leaves the library; the user's file is never touched.
 */
class OwnFiles(
    private val core: CoreGateway,
    private val dir: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    // Outlives the screen: a large file takes a while.
    private val scope = CoroutineScope(SupervisorJob() + io)
    private val one = Mutex()
    private val _state = MutableStateFlow(OwnFilesState())
    val state: StateFlow<OwnFilesState> = _state.asStateFlow()

    /** Starts looking after the copies. */
    fun watch() {
        scope.launch { sweep() }
        scope.launch { core.events.filter { it == CoreEvent.LibraryChanged }.conflate().collect { sweep() } }
    }

    fun add(files: List<PickedFile>, folderIds: List<Long>) {
        if (files.isEmpty()) return
        _state.update { OwnFilesState(busy = true) }
        scope.launch {
            val done = try {
                one.withLock {
                    val paths = files.map { keep(it).path }
                    OwnFilesState(result = core.call { addFiles(paths, folderIds) })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("OwnFiles", "Adding files", e)
                OwnFilesState(error = e.uiText())
            }
            // What couldn't be read isn't kept.
            sweep()
            _state.value = done
        }
    }

    fun shown() = _state.update { it.copy(result = null, error = null) }

    /** Our copy of a file: the one that is there when it was added before. */
    private fun keep(file: PickedFile): File {
        val name = file.name.replace(Regex("[/\\\\\\x00]"), "_").trimStart('.').takeLast(120).ifBlank { "file" }
        // The core turns down other kinds by their name, without a copy.
        if (name.substringAfterLast('.').lowercase() !in KINDS) return File(dir, name)
        var place = File(dir, name)
        var other = 2
        // Two files of one name (chapter 1 of two series) each get a place; the core reads the name.
        while (place.exists() && (file.size == null || place.length() != file.size)) place = File(File(dir, (other++).toString()), name)
        if (place.exists()) return place
        place.parentFile?.mkdirs()
        val part = File(place.path + PART)
        try {
            file.open().use { from -> part.outputStream().use { from.copyTo(it, 1 shl 16) } }
            check(part.renameTo(place)) { "Could not keep ${place.name}" }
        } finally {
            part.delete()
        }
        return place
    }

    /** Deletes copies that no title in the library has. */
    internal suspend fun sweep() = one.withLock {
        try {
            val kept = core.call {
                library(null).filter { it.sourceId == OWN_FILES }.flatMap { storedChapters(OWN_FILES, it.key) }.mapTo(HashSet()) { it.key }
            }
            withContext(io) {
                dir.walkBottomUp().filter { it != dir }.forEach { if (it.isFile && it.path !in kept) it.delete() else if (it.isDirectory) it.delete() }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("OwnFiles", "Clearing copies", e)
        }
    }

    companion object {
        private const val PART = ".part"
        private val KINDS = setOf("cbz", "zip", "epub", "pdf")

        /** What the file picker offers. Many apps don't know what a CBZ is and call it "octet-stream". */
        val TYPES = arrayOf(
            "application/zip", "application/x-zip-compressed", "application/pdf", "application/epub+zip",
            "application/x-cbz", "application/vnd.comicbook+zip", "application/octet-stream",
        )

        private val instances = WeakHashMap<CoreGateway, OwnFiles>()

        @Synchronized
        fun of(context: Context, core: CoreGateway): OwnFiles =
            instances.getOrPut(core) { OwnFiles(core, File(context.applicationContext.filesDir, "own-files")) }

        /** Name and size of what the user picked; [Uri]s say neither. */
        fun picked(context: Context, uri: Uri): PickedFile {
            val resolver = context.applicationContext.contentResolver
            var name = uri.lastPathSegment.orEmpty().substringAfterLast('/')
            var size: Long? = null
            runCatching {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst()) {
                        it.getString(0)?.let { said -> name = said }
                        if (!it.isNull(1)) size = it.getLong(1)
                    }
                }
            }
            // The core goes by the ending.
            if ('.' !in name) runCatching { resolver.getType(uri) }.getOrNull()?.let(::ending)?.let { name = "$name.$it" }
            return PickedFile(name, size) { checkNotNull(resolver.openInputStream(uri)) { "$name can't be opened" } }
        }

        private fun ending(type: String): String? = when {
            "cbz" in type || "comicbook" in type -> "cbz"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(type)
        }

        /** Files that another app opens with Comicly or shares to it. */
        fun handle(context: Context, core: CoreGateway, intent: Intent) {
            val uris = when (intent.action) {
                Intent.ACTION_VIEW -> listOfNotNull(intent.data?.takeIf { it.scheme == "content" })
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> emptyList()
            }.filter { it.scheme == "content" }
            if (uris.isNotEmpty()) of(context, core).add(uris.map { picked(context, it) }, emptyList())
        }
    }
}

/** Starts it with the app: the core reads archives itself and asks about PDFs. */
fun installOwnFiles(context: Context, core: CoreGateway) {
    core.setPdfReader(PdfPages)
    OwnFiles.of(context, core).watch()
}
