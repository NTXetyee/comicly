package app.comicly.devicesync

import android.util.Log
import app.comicly.R
import app.comicly.core.CoreException
import app.comicly.core.DeviceSyncResult
import app.comicly.core.SyncedDevice
import app.comicly.data.CoreGateway
import app.comicly.ui.common.UiText
import app.comicly.ui.common.uiText
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A file in the shared folder. [modified] in milliseconds, 0 when the folder doesn't say. */
data class SharedFile(val name: String, val size: Long, val modified: Long)

/** "Comicly Sync" in the folder the user picked. [sub] is null for itself, or [SOURCES]. Every call may throw. */
interface SharedFolder {
    fun list(sub: String?): List<SharedFile>
    fun read(sub: String?, name: String, to: File)

    /** Writes over a file of that name. */
    fun write(sub: String?, name: String, from: File)
    fun delete(name: String)

    companion object {
        const val SOURCES = "sources"
    }
}

/** What has to be known about the picked folder until next time. */
interface DeviceSyncStore {
    var uri: String?
    var name: String?

    /** Through Google Drive without a folder. */
    var google: Boolean

    /** The file this device writes. */
    var own: String?

    /** Which state of it is in the shared folder. */
    var pushed: String?

    fun clear() {
        uri = null
        name = null
        google = false
        own = null
        pushed = null
    }

    class InMemory : DeviceSyncStore {
        override var uri: String? = null
        override var name: String? = null
        override var google = false
        override var own: String? = null
        override var pushed: String? = null
    }
}

data class DeviceSyncState(
    val loaded: Boolean = false,
    /** Name of the picked folder; null without one. */
    val folder: String? = null,
    /** Google Drive without a folder. */
    val google: GoogleAccount? = null,
    val googleOffered: Boolean = false,
    /** Google's page is open in the browser. */
    val signingIn: Boolean = false,
    val deviceName: String = "",
    val syncing: Boolean = false,
    /** The last round that worked, seconds since 1970. */
    val lastAt: Long? = null,
    /** What the last round since the app started brought. */
    val result: DeviceSyncResult? = null,
    val error: UiText? = null,
    val others: List<SyncedDevice> = emptyList(),
) {
    val on: Boolean get() = folder != null || google != null
}

/**
 * Sync between devices (the core does it, device_sync.rs). The core works on a folder with a path, and
 * Android opens a picked folder only file by file: so the core gets a folder of its own ([mirror]), and a
 * round fetches the other devices' files into it before, and hands over this device's file after. Through
 * Google Drive the core does all of that itself.
 */
class DeviceSync(
    private val core: CoreGateway,
    private val mirror: File,
    private val store: DeviceSyncStore,
    private val open: (uri: String) -> SharedFolder,
    private val defaultName: String,
    private val drive: GoogleDrive,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val one = Mutex()
    private val dir = File(mirror, "Comicly Sync")
    private var restored = false
    private val _state = MutableStateFlow(DeviceSyncState())
    val state: StateFlow<DeviceSyncState> = _state.asStateFlow()
    val isOn: Boolean get() = store.uri != null || store.google
    val throughGoogle: Boolean get() = store.google

    suspend fun load() = show()

    /** Starts with a folder, or moves to another one. The library stays; both sides meet as if for the first time. */
    suspend fun turnOn(uri: String, folderName: String): Boolean = one.withLock {
        val name = currentName()
        try {
            leave(name)
            withContext(io) { mirror.mkdirs() }
            core.call { setDeviceSync(mirror.path, name) }
        } catch (e: CoreException) {
            store.clear()
            show()
            _state.update { it.copy(error = e.uiText()) }
            return@withLock false
        }
        store.uri = uri
        store.name = folderName
        show()
        true
    }

    /**
     * Signs in to Google: [open] shows its page in the browser, [done] is what the browser says afterwards. True
     * once syncing is on. Cancelling it, or asking again, leaves everything as it was.
     */
    suspend fun signIn(done: String, open: (url: String) -> Unit): Boolean {
        _state.update { it.copy(signingIn = true, error = null) }
        try {
            val answer = LoopbackReply().use { reply ->
                open(drive.signInUrl(reply.address))
                reply.await(done)
            }
            return one.withLock { finish(answer) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DeviceSync", "No sign-in", e)
            _state.update { it.copy(error = if (e is CoreException) e.uiText() else UiText.res(R.string.devsync_no_sign_in)) }
            return false
        } finally {
            _state.update { it.copy(signingIn = false) }
        }
    }

    private suspend fun finish(answer: String): Boolean {
        val (uri, own) = store.uri to store.own
        drive.finish(answer, currentName())
        // Only now: a sign-in that fails must not end syncing through a folder.
        if (uri != null) {
            withContext(io) {
                if (own != null) runCatching { open(uri).delete(own) }
                mirror.deleteRecursively()
            }
        }
        store.clear()
        store.google = true
        restored = true
        _state.update { it.copy(result = null, error = null) }
        show()
        return true
    }

    /** The library stays as it is. This device's file leaves the folder, so the others stop listing it. */
    suspend fun turnOff() = one.withLock {
        leave(currentName())
        show()
    }

    private suspend fun leave(name: String) {
        val (uri, own) = store.uri to store.own
        if (uri != null && own != null) withContext(io) { runCatching { open(uri).delete(own) } }
        restore()
        core.call { setDeviceSync(null, name) }
        if (store.google) drive.forget()
        store.clear()
        withContext(io) { mirror.deleteRecursively() }
        _state.update { it.copy(result = null, error = null) }
    }

    suspend fun rename(name: String) {
        val wanted = name.trim().take(40)
        if (wanted.isEmpty() || !isOn) return
        one.withLock {
            try {
                core.call { renameSyncDevice(wanted) }
            } catch (e: CoreException) {
                _state.update { it.copy(error = e.uiText()) }
            }
            show()
        }
    }

    /** One round. Does nothing while syncing is off. */
    suspend fun sync() = one.withLock {
        if (!isOn) return@withLock
        _state.update { it.copy(syncing = true) }
        try {
            restore()
            val folder = store.uri?.let { withContext(io) { open(it).also(::fetch) } }
            val result = core.call { syncDevices() }
            if (folder != null) withContext(io) { hand(folder) }
            _state.update { it.copy(result = result, error = null) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("DeviceSync", "A round failed", e)
            _state.update { it.copy(result = null, error = problem(e)) }
        } finally {
            _state.update { it.copy(syncing = false) }
        }
        show()
    }

    private suspend fun restore() {
        if (restored || !store.google) return
        drive.restore()
        restored = true
    }

    private fun problem(e: Exception): UiText = when (e) {
        is CoreException -> e.uiText()
        is SecurityException, is FileNotFoundException -> UiText.res(R.string.devsync_folder_gone)
        else -> UiText.res(R.string.devsync_folder_away)
    }

    /** The other devices' files, as they are in the shared folder now. */
    private fun fetch(folder: SharedFolder) {
        dir.mkdirs()
        val there = folder.list(null).filter { it.name.endsWith(ENDING) && it.name != store.own }
        there.forEach { bring(folder, null, it, File(dir, it.name)) }
        // A device that stopped syncing took its file along.
        val names = there.mapTo(HashSet()) { it.name }
        dir.listFiles().orEmpty().filter { it.name.endsWith(ENDING) && it.name != store.own && it.name !in names }.forEach { it.delete() }
        val sources = File(dir, SharedFolder.SOURCES)
        folder.list(SharedFolder.SOURCES).filter { it.name.endsWith(".aix") }.forEach {
            sources.mkdirs()
            bring(folder, SharedFolder.SOURCES, it, File(sources, it.name))
        }
    }

    private fun bring(folder: SharedFolder, sub: String?, file: SharedFile, to: File) {
        // The core tells by time and size whether a file is new, so ours has the time of the one there.
        if (to.exists() && file.modified > 0 && to.length() == file.size && to.lastModified() == file.modified) return
        val part = File(to.path + ".part")
        try {
            folder.read(sub, file.name, part)
            if (file.modified > 0) part.setLastModified(file.modified)
            to.delete()
            if (!part.renameTo(to)) throw IOException("Couldn't keep ${file.name}")
        } finally {
            part.delete()
        }
    }

    /** This device's file, when it says something new or is missing there; and sources that are in no list. */
    private fun hand(folder: SharedFolder) {
        val there = folder.list(null).mapTo(HashSet()) { it.name }
        val own = dir.listFiles().orEmpty().filter { it.name.endsWith(ENDING) && (it.name == store.own || it.name !in there) }
            .maxByOrNull { it.lastModified() } ?: return
        val sources = File(dir, SharedFolder.SOURCES).listFiles().orEmpty().filter { it.name.endsWith(".aix") }
        if (sources.isNotEmpty()) {
            val known = folder.list(SharedFolder.SOURCES).associate { it.name to it.size }
            // Before the file that speaks of them.
            sources.filter { known[it.name] != it.length() }.forEach { folder.write(SharedFolder.SOURCES, it.name, it) }
        }
        val now = "${own.lastModified()} ${own.length()}"
        if (own.name in there && store.pushed == now) return
        store.own = own.name
        folder.write(null, own.name, own)
        store.pushed = now
    }

    private suspend fun currentName(): String =
        runCatching { core.call { deviceSyncState() } }.getOrNull()?.deviceName?.takeIf { it.isNotBlank() } ?: defaultName

    private suspend fun show() {
        val s = runCatching { core.call { deviceSyncState() } }.getOrNull() ?: return
        val google = if (store.google) runCatching { drive.account() }.getOrNull() else null
        _state.update {
            it.copy(
                loaded = true,
                folder = if (store.uri != null) store.name.orEmpty() else null,
                google = google,
                googleOffered = drive.available,
                deviceName = s.deviceName.ifBlank { defaultName },
                lastAt = s.lastAt,
                others = s.others,
            )
        }
    }

    companion object {
        private const val ENDING = ".comiclysync"
    }
}
