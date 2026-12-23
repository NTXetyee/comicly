package app.comicly.downloads

import android.content.Context
import android.os.Environment
import java.io.File

/** Where the app may keep downloads: its own folder, or its folder on a removable card. */
object DownloadStorage {
    /** The core's default, `<data_dir>/downloads`. */
    fun phoneDir(context: Context): File = File(context.filesDir, "downloads")

    /** The app's download folder on each mounted SD card. */
    fun cardDirs(context: Context): List<File> = context.getExternalFilesDirs(null)
        .filterNotNull()
        .filter {
            runCatching {
                Environment.isExternalStorageRemovable(it) && Environment.getExternalStorageState(it) == Environment.MEDIA_MOUNTED
            }.getOrDefault(false)
        }
        .map { File(it, "downloads") }
}

/** Keeps downloaded pages out of gallery apps. Creates the folder if it's missing. */
fun hideFromGallery(dir: File) {
    runCatching {
        dir.mkdirs()
        File(dir, ".nomedia").createNewFile()
    }
}
