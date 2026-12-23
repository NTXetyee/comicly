package app.comicly.ui.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import app.comicly.R
import app.comicly.data.PageFiles
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Save, share and copy for one page (R7). The image goes out as it came from the source. */
class PageExport(
    private val context: Context,
    private val scope: CoroutineScope,
    private val file: File,
    private val name: String,
    private val picker: ManagedActivityResultLauncher<String, android.net.Uri?>,
    private val show: (String) -> Unit,
    private val done: () -> Unit,
) {
    private val type = PageFiles.imageType(file) ?: "image/jpeg"
    private val fileName = name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").replace(Regex("\\s+"), " ").trim().take(120) + "." +
        when (type) {
            "image/jpeg" -> "jpg"
            else -> type.substringAfter('/')
        }

    /** Into Pictures/Comicly; Android 8 and 9 ask where (saving there would need a storage permission). */
    fun save() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            picker.launch(fileName)
            return
        }
        scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { saveToPictures() }.isSuccess }
            show(context.getString(if (saved) R.string.reader_saved else R.string.reader_save_failed))
            done()
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun saveToPictures() {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, type)
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Comicly")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: throw IOException("No media store")
        try {
            resolver.openOutputStream(uri).use { out -> file.inputStream().use { it.copyTo(out ?: throw IOException("Can't write")) } }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    fun share() = withSharedCopy { uri ->
        val send = Intent(Intent.ACTION_SEND)
            .setType(type)
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
    }

    fun copy() = withSharedCopy { uri ->
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newUri(context.contentResolver, name, uri))
        // Android 13 and later show what was copied by themselves.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) show(context.getString(R.string.reader_copied))
    }

    /** Other apps read a copy under a proper name; the page cache may drop the original meanwhile. */
    private fun withSharedCopy(use: (android.net.Uri) -> Unit) {
        scope.launch {
            val uri = withContext(Dispatchers.IO) {
                runCatching {
                    val dir = File(context.cacheDir, "shared").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    FileProvider.getUriForFile(context, "${context.packageName}.files", file.copyTo(File(dir, fileName), overwrite = true))
                }.getOrNull()
            }
            if (uri != null) use(uri) else show(context.getString(R.string.reader_save_failed))
            done()
        }
    }

    fun picked(uri: android.net.Uri?) {
        if (uri == null) return
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri).use { out -> file.inputStream().use { it.copyTo(out ?: throw IOException("Can't write")) } }
                }.isSuccess
            }
            show(context.getString(if (saved) R.string.reader_saved_file else R.string.reader_save_failed))
            done()
        }
    }
}

@Composable
fun rememberPageExport(file: File, name: String, show: (String) -> Unit, onDone: () -> Unit): PageExport {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val holder = remember { arrayOfNulls<PageExport>(1) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { holder[0]?.picked(it) }
    return remember(file, name) { PageExport(context, scope, file, name, picker, show, onDone) }.also { holder[0] = it }
}
