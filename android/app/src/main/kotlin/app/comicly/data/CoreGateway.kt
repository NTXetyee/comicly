package app.comicly.data

import androidx.annotation.StringRes
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.Core
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.EventListener
import app.comicly.core.Filter
import app.comicly.core.FilterValue
import app.comicly.core.Folder
import app.comicly.core.HistoryEntry
import app.comicly.core.ImageRequest
import app.comicly.core.LibraryItem
import app.comicly.core.Listing
import app.comicly.core.MangaPage
import app.comicly.core.MangaWithChapters
import app.comicly.core.OnboardingStep
import app.comicly.core.PdfReader
import app.comicly.core.SearchListener
import app.comicly.core.SourceInfo
import app.comicly.core.SourceList
import app.comicly.core.SourceResults
import app.comicly.files.OWN_FILES
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * The app's only door to the Rust core. Every call runs on [io] (network calls may block), core
 * events become a Flow. All rules (validation, ordering, sync, sources) live in the core.
 *
 * Unit tests build it on `Core.inMemory()` (demo source included) with a test dispatcher.
 */
class CoreGateway(
    private val core: Core,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Fetch source lists that were never refreshed (first launch). Off in unit tests (no network). */
    val autoRefreshLists: Boolean = true,
) {
    // Roomy: downloads report every page, and a slow collector must not lose a "changed" event.
    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 1024)
    private val listeners = CopyOnWriteArrayList<(CoreEvent) -> Unit>()

    /** Change notifications. Emitted from core threads; collectors run in their own context. */
    val events: Flow<CoreEvent> = _events.asSharedFlow()

    init {
        core.subscribe(object : EventListener {
            // Nothing may be thrown back into the core: it calls this while holding its own locks,
            // and a panic there would stop downloads until the app restarts.
            override fun onEvent(event: CoreEvent) {
                listeners.forEach { runCatching { it(event) } }
                runCatching { _events.tryEmit(event) }
            }
        })
    }

    val coreVersion: String by lazy { app.comicly.core.coreVersion() }

    /**
     * Runs [block] on the core, off the main thread. Any core call without a named wrapper below goes
     * through here: `core.call { trackerSync(tracker, true) }`. Throws [CoreException].
     */
    suspend fun <T> call(block: Core.() -> T): T = withContext(io) { core.block() }

    /**
     * Called on the core's own thread, before the call that caused the event returns. For services
     * that must not miss one (a refreshed tracker token); screens collect [events].
     */
    fun addListener(listener: (CoreEvent) -> Unit) {
        listeners += listener
    }

    /** Shows the browser check (B6). Set by the UI while it is on screen; null in the background. */
    @Volatile
    var browserCheck: (suspend (url: String) -> WebSessionData?)? = null

    /** One browser check at a time, shared by source calls and page images. */
    val challenges = ChallengeGate(
        prompt = { url -> browserCheck?.invoke(url) },
        store = { url, session -> call { setWebSession(url, session.cookies, session.userAgent) } },
    )

    /**
     * Like [call], for calls that load from a source: when the site asks for a browser check, it is
     * shown and the call runs once more. Closing the browser fails the call with the original error; a
     * site that asks again right after the check has refused ([refusedAfterCheck]).
     */
    suspend fun <T> sourceCall(block: Core.() -> T): T = try {
        call(block)
    } catch (e: CoreException.Challenge) {
        challenges.pass(e.message.orEmpty()) ?: throw e
        try {
            call(block)
        } catch (again: CoreException.Challenge) {
            throw again.apply { addSuppressed(e) }
        }
    }

    // Folders & library
    suspend fun folders(): List<Folder> = call { folders() }
    suspend fun createFolder(name: String): Folder = call { createFolder(name) }
    suspend fun renameFolder(id: Long, name: String) = call { renameFolder(id, name) }
    suspend fun deleteFolder(id: Long) = call { deleteFolder(id) }
    suspend fun reorderFolders(ids: List<Long>) = call { reorderFolders(ids) }
    suspend fun library(folderId: Long?): List<LibraryItem> = call { library(folderId) }
    suspend fun libraryCount(): Int = call { libraryCount().toInt() }
    suspend fun addToLibrary(sourceId: String, key: String, folderIds: List<Long>): Long = call { addToLibrary(sourceId, key, folderIds) }
    suspend fun removeFromLibrary(titleId: Long) = call { removeFromLibrary(titleId) }
    suspend fun titleFolders(titleId: Long): List<Long> = call { titleFolders(titleId) }
    suspend fun setTitleFolders(titleId: Long, folderIds: List<Long>) = call { setTitleFolders(titleId, folderIds) }

    // Settings & onboarding
    suspend fun settings(): AppSettings = call { settings() }
    suspend fun setSettings(settings: AppSettings) = call { setSettings(settings) }
    suspend fun pendingOnboardingSteps(): List<OnboardingStep> = call { onboardingState().pendingSteps }
    suspend fun completeOnboardingStep(step: OnboardingStep) = call { completeOnboardingStep(step) }

    // Source lists & sources
    suspend fun sourceLists(): List<SourceList> = call { sourceLists() }
    suspend fun addSourceList(url: String): SourceList = call { addSourceList(url) }
    suspend fun removeSourceList(url: String) = call { removeSourceList(url) }
    suspend fun refreshSourceLists(): List<SourceList> = call { refreshSourceLists() }
    suspend fun availableSources(): List<SourceInfo> = call { availableSources() }
    suspend fun installedSources(): List<SourceInfo> = call { installedSources() }
    suspend fun installSource(id: String): SourceInfo = call { installSource(id) }
    suspend fun updateSource(id: String): SourceInfo = call { updateSource(id) }
    suspend fun uninstallSource(id: String) = call { uninstallSource(id) }
    /** Sideloads a source file (.aix) picked by the user. */
    suspend fun installSourcePackage(data: ByteArray): SourceInfo = call { installSourcePackage(data) }
    suspend fun setPreferredSource(id: String?) = call { setPreferredSource(id) }
    suspend fun sourceListings(sourceId: String): List<Listing> = sourceCall { sourceListings(sourceId) }
    suspend fun sourceFilters(sourceId: String): List<Filter> = sourceCall { sourceFilters(sourceId) }
    suspend fun browse(sourceId: String, listingId: String?, query: String?, filters: List<FilterValue>, page: Int): MangaPage =
        sourceCall { browse(sourceId, listingId, query, filters, page.toUInt()) }

    /** Results arrive per source on [onResults] (from worker threads) as each source finishes. */
    suspend fun globalSearch(query: String, onResults: (SourceResults) -> Unit): List<SourceResults> = call {
        globalSearchStreaming(
            query,
            object : SearchListener {
                override fun onSourceResults(results: SourceResults) = onResults(results)
            },
        )
    }

    // Titles & history
    suspend fun mangaWithChapters(sourceId: String, key: String): MangaWithChapters = sourceCall { mangaWithChapters(sourceId, key) }
    suspend fun recordOpened(sourceId: String, key: String) = call { recordOpened(sourceId, key) }
    suspend fun history(limit: Int, offset: Int): List<HistoryEntry> = call { history(limit.toUInt(), offset.toUInt()) }
    suspend fun removeHistory(entryId: Long) = call { removeHistory(entryId) }
    suspend fun clearHistory() = call { clearHistory() }

    /**
     * URL plus the source's headers for covers. Never on the main thread: it waits while the source loads
     * something ([SourceImages]).
     */
    fun imageRequest(sourceId: String, url: String): ImageRequest = core.imageRequest(sourceId, url)

    /** Tells the core how to look into PDFs. */
    fun setPdfReader(reader: PdfReader) = core.setPdfReader(reader)

    /** "Comicly backup 2026-12-29.comicly". Only looks at the clock. */
    fun backupFileName(): String = core.backupFileName()

    /**
     * Whether Resume can open the title: its source is here, or the chapter it goes on with is downloaded.
     * Imported titles without a source have nothing to load.
     */
    suspend fun canResume(sourceId: String, key: String): Boolean = sourceId == OWN_FILES || call {
        installedSources().any { it.id == sourceId } ||
            resumePoint(sourceId, key)?.chapter?.key?.let { it in downloadedChapters(sourceId, key) } == true
    }
}

/** The user passed the site's check and it still says no: "try again" would only go round in circles. */
val CoreException.Challenge.refusedAfterCheck: Boolean get() = suppressed.any { it is CoreException.Challenge }

/** User-facing message for a core error. */
@StringRes
fun CoreException.messageRes(): Int = when (this) {
    is CoreException.InvalidName -> R.string.error_invalid_name
    is CoreException.DuplicateName -> R.string.error_duplicate_name
    is CoreException.FolderLocked -> R.string.error_folder_locked
    is CoreException.FolderNotFound -> R.string.error_folder_not_found
    is CoreException.Database -> R.string.error_database
    is CoreException.Network -> R.string.error_network
    is CoreException.Source -> R.string.error_source
    is CoreException.SourceNotFound -> R.string.error_source_not_found
    is CoreException.SourceNotInstalled -> R.string.error_source_not_installed
    is CoreException.InvalidSourceList -> R.string.error_invalid_list
    is CoreException.DuplicateSourceList -> R.string.error_duplicate_list
    is CoreException.InvalidPackage -> R.string.error_invalid_package
    is CoreException.TitleNotFound -> R.string.error_title_not_found
    is CoreException.Challenge -> R.string.error_challenge
    is CoreException.Tracker -> R.string.error_tracker
    is CoreException.TrackerSignedOut -> R.string.error_tracker_signed_out
    is CoreException.Backup -> R.string.error_backup
    is CoreException.File -> R.string.error_file
}

/** Message for any failure in a core call (core errors, or anything unexpected). */
@StringRes
fun Throwable.userMessageRes(): Int = (this as? CoreException)?.messageRes() ?: R.string.error_database
