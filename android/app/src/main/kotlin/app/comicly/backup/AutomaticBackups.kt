package app.comicly.backup

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.core.content.edit
import app.comicly.data.CoreGateway
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A folder the user picked in Android's own dialog. It can only be reached through the system, not by path. */
interface BackupFolder {
    fun names(): List<String>
    /** Makes a new file; there is none called [name] yet. */
    fun write(name: String, file: File)
    fun delete(name: String)
}

/** What this device remembers about the folder. */
interface BackupFolderStore {
    var uri: String?

    /** In words for the user: "Documents/Comicly". */
    var name: String?

    /** The backup that was copied there last. */
    var copied: String?

    /** The last copy failed: the folder is gone, or Android took the permission back. */
    var failed: Boolean

    class InMemory(override var uri: String? = null, override var name: String? = null) : BackupFolderStore {
        override var copied: String? = null
        override var failed = false
    }
}

/**
 * The daily backup. The core decides when one is due and writes it to [dir], inside the app. When the user
 * picked a folder, the newest one is copied there: the core can't write to such a folder itself (STUB,
 * CORE_REQUESTS #21: keeping the last seven there is the core's rule, repeated here).
 */
class AutomaticBackups(
    private val core: CoreGateway,
    private val dir: File,
    val store: BackupFolderStore,
    private val open: (uri: String) -> BackupFolder,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val one = Mutex()

    /** Failures are kept for the Backups page: the core's own in its settings, the folder's in [store]. */
    suspend fun run() = one.withLock { write(fresh = false) }

    /** Before something big, such as an update: the library as it is now, unless the user turned these backups off. */
    suspend fun runFresh() = one.withLock { write(fresh = true) }

    /** [fresh]: the newest one is written again, as the library is now, also when today's was made already. */
    private suspend fun write(fresh: Boolean) {
        try {
            val today = core.call { automaticBackup(dir.path) }
            if (fresh && today == null) newest()?.let { file -> core.call { createBackup(file.path) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("Backups", "Automatic backup", e)
        }
        if (runCatching { core.call { backupSettings() }.automatic }.getOrDefault(false)) withContext(io) { copyNewest() }
    }

    private fun newest(): File? = dir.listFiles().orEmpty().filter { it.name.isAutomaticBackup() }.maxByOrNull { it.name }

    private fun copyNewest() {
        val uri = store.uri ?: return
        val newest = newest() ?: return
        store.failed = try {
            val folder = open(uri)
            // Looked up every time: a folder that was deleted or emptied is noticed, and filled again.
            val there = folder.names().toSet()
            if (store.copied != newest.name || newest.name !in there) folder.write(freeName(newest.name, there), newest)
            // Their names sort by date. Only after the new one is safely there.
            folder.names().filter { it.isAutomaticBackup() }.sortedDescending().drop(KEEP).forEach { runCatching { folder.delete(it) } }
            store.copied = newest.name
            false
        } catch (e: Exception) {
            Log.w("Backups", "Copying to the chosen folder", e)
            true
        }
    }

    /**
     * Never over a file that is there: after a reinstall, today's backup in the old folder holds the library
     * that the user wants back.
     */
    private fun freeName(name: String, there: Set<String>): String {
        val base = name.removeSuffix(".comicly")
        return generateSequence(1) { it + 1 }.map { if (it == 1) name else "$base ($it).comicly" }.first { it !in there }
    }

    /** The user picked another folder: it gets the newest backup at once, so the choice shows that it works. */
    suspend fun choose(uri: String, name: String) {
        one.withLock {
            store.uri = uri
            store.name = name
            store.copied = null
            store.failed = false
            write(fresh = true)
        }
    }

    companion object {
        /** As many as the core keeps. */
        const val KEEP = 7

        private fun String.isAutomaticBackup() = startsWith("Comicly automatic backup ") && endsWith(".comicly")

        @Volatile
        private var instance: AutomaticBackups? = null

        fun of(context: Context, core: CoreGateway): AutomaticBackups = instance ?: synchronized(this) {
            instance ?: AutomaticBackups(core, File(context.filesDir, "automatic-backups"), StoredFolder(context), { TreeFolder(context.applicationContext, Uri.parse(it)) })
                .also { instance = it }
        }
    }
}

/** Asks for the daily backup a little after the app opened, and every hour while it stays open. */
fun installAutomaticBackups(app: Application, core: CoreGateway) {
    CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
        // Out of the way of the start: covers, sync and the library refresh go first.
        delay(20.seconds)
        while (true) {
            AutomaticBackups.of(app, core).run()
            delay(1.hours)
        }
    }
}

private class StoredFolder(context: Context) : BackupFolderStore {
    private val prefs = context.applicationContext.getSharedPreferences("backups", Context.MODE_PRIVATE)
    override var uri: String?
        get() = prefs.getString("folder", null)
        set(value) = prefs.edit { putString("folder", value) }
    override var name: String?
        get() = prefs.getString("name", null)
        set(value) = prefs.edit { putString("name", value) }
    override var copied: String?
        get() = prefs.getString("copied", null)
        set(value) = prefs.edit { putString("copied", value) }
    override var failed: Boolean
        get() = prefs.getBoolean("failed", false)
        set(value) = prefs.edit { putBoolean("failed", value) }
}

private class TreeFolder(context: Context, private val tree: Uri) : BackupFolder {
    private val resolver = context.contentResolver
    private val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    private fun files(): Map<String, Uri> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val columns = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val found = HashMap<String, Uri>()
        val rows = resolver.query(children, columns, null, null, null) ?: throw FileNotFoundException("The folder is gone")
        rows.use { while (it.moveToNext()) found[it.getString(1)] = DocumentsContract.buildDocumentUriUsingTree(tree, it.getString(0)) }
        return found
    }

    override fun names() = files().keys.toList()

    override fun write(name: String, file: File) {
        val target = DocumentsContract.createDocument(resolver, root, "application/octet-stream", name) ?: throw IOException("No new file")
        try {
            val out = resolver.openOutputStream(target, "wt") ?: throw IOException("Can't write")
            out.use { to -> file.inputStream().use { it.copyTo(to) } }
        } catch (e: Exception) {
            // Half a backup must not look like one.
            runCatching { DocumentsContract.deleteDocument(resolver, target) }
            throw e
        }
    }

    override fun delete(name: String) {
        files()[name]?.let { DocumentsContract.deleteDocument(resolver, it) }
    }
}

/** Keeps the permission for a folder picked just now, and gives back the one for the folder before. */
fun Context.keepBackupFolder(uri: Uri, before: String?) {
    val access = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    contentResolver.takePersistableUriPermission(uri, access)
    if (before != null && before != uri.toString()) runCatching { contentResolver.releasePersistableUriPermission(Uri.parse(before), access) }
}

/** "Documents/Comicly" on the device's storage, else the folder's own name. */
fun Context.backupFolderName(tree: Uri): String {
    val id = DocumentsContract.getTreeDocumentId(tree)
    if (tree.authority == "com.android.externalstorage.documents") {
        id.substringAfter(':', "").takeIf { it.isNotEmpty() }?.let { return it }
    }
    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
    val name = runCatching {
        contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull()
    return name ?: id
}
