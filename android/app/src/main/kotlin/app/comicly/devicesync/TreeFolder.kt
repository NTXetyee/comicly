package app.comicly.devicesync

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * The shared folder through Android's folder access. The user picks any folder; Comicly's own is made in it, as
 * on Windows, or is the picked one when it has that name.
 */
internal class TreeFolder(context: Context, private val tree: Uri) : SharedFolder {
    private val resolver = context.applicationContext.contentResolver

    private class Entry(val id: String, val name: String, val folder: Boolean, val size: Long, val modified: Long)

    private val root = DocumentsContract.getTreeDocumentId(tree)
    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)

    /**
     * What is in a folder. Cloud apps answer at once with what they know and go on asking their server: waits
     * for the whole answer, or another device's file would seem to be gone.
     */
    private fun children(id: String): List<Entry> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id)
        runCatching { resolver.refresh(children, null, null) }
        val end = System.nanoTime() + WAIT_MS * 1_000_000
        while (true) {
            val rows = resolver.query(children, COLUMNS, null, null, null) ?: throw FileNotFoundException("The folder is gone")
            rows.use {
                val extras = it.extras
                extras?.getString(DocumentsContract.EXTRA_ERROR)?.let { said -> throw IOException(said) }
                if (extras?.getBoolean(DocumentsContract.EXTRA_LOADING) != true) {
                    return buildList {
                        while (it.moveToNext()) {
                            add(Entry(it.getString(0), it.getString(1).orEmpty(), it.getString(2) == Document.MIME_TYPE_DIR, it.getLong(3), it.getLong(4)))
                        }
                    }
                }
            }
            if (System.nanoTime() > end) throw IOException("The folder is still loading")
            Thread.sleep(400)
        }
    }

    private val home: List<String> by lazy { findHome() }

    /** Comicly's folders. More than one when two devices each made theirs before seeing the other's: all are read. */
    private fun findHome(): List<String> {
        val name = resolver.query(uri(root), arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: throw FileNotFoundException("The folder is gone")
        if (name == NAME) return listOf(root)
        // A cloud app on a PC calls the second one "Comicly Sync (1)".
        val found = children(root).filter { it.folder && (it.name == NAME || it.name.matches(Regex("$NAME \\(\\d+\\)"))) }.map { it.id }
        if (found.isEmpty()) return listOf(create(root, Document.MIME_TYPE_DIR, NAME))
        // Written to: the one most devices use, the same one on every device.
        return if (found.size == 1) found else found.sortedWith(compareByDescending<String> { id -> children(id).count { it.name.endsWith(".comiclysync") } }.thenBy { it })
    }

    private fun create(parent: String, type: String, name: String): String =
        DocumentsContract.getDocumentId(DocumentsContract.createDocument(resolver, uri(parent), type, name) ?: throw IOException("$name couldn't be made"))

    private fun folders(sub: String?): List<String> =
        if (sub == null) home else home.flatMap { id -> children(id).filter { it.folder && it.name == sub }.map { it.id } }

    private fun files(sub: String?): List<Entry> =
        folders(sub).flatMap(::children).filter { !it.folder }.groupBy { it.name }.map { (_, same) -> same.maxBy { it.modified } }

    override fun list(sub: String?) = files(sub).map { SharedFile(it.name, it.size, it.modified) }

    override fun read(sub: String?, name: String, to: File) {
        val file = files(sub).firstOrNull { it.name == name } ?: throw IOException("$name is gone")
        val from = resolver.openInputStream(uri(file.id)) ?: throw IOException("$name can't be opened")
        from.use { input -> to.outputStream().use { input.copyTo(it) } }
    }

    override fun write(sub: String?, name: String, from: File) {
        val parent = if (sub == null) home.first() else folders(sub).firstOrNull() ?: create(home.first(), Document.MIME_TYPE_DIR, sub)
        val target = uri(files(sub).firstOrNull { it.name == name }?.id ?: create(parent, "application/octet-stream", name))
        // Not every app knows "wt"; a longer old end does no harm, readers stop where the new one ends.
        val out = runCatching { resolver.openOutputStream(target, "wt") }.getOrNull() ?: resolver.openOutputStream(target, "w") ?: throw IOException("$name can't be written")
        out.use { to -> from.inputStream().use { it.copyTo(to) } }
    }

    override fun delete(name: String) {
        home.flatMap(::children).filter { it.name == name }.forEach { DocumentsContract.deleteDocument(resolver, uri(it.id)) }
    }

    private companion object {
        const val NAME = "Comicly Sync"
        const val WAIT_MS = 15_000L
        val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
    }
}

/** "Documents/Comicly" on the device, "Drive › Comicly" in a cloud app. */
fun Context.sharedFolderName(tree: Uri, folder: String): String {
    if (tree.authority == "com.android.externalstorage.documents") return folder
    val app = runCatching {
        packageManager.resolveContentProvider(requireNotNull(tree.authority), 0)?.applicationInfo?.loadLabel(packageManager)?.toString()
    }.getOrNull()
    return if (app.isNullOrBlank()) folder else "$app › $folder"
}
