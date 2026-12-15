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
import app.comicly.core.SearchListener
import app.comicly.core.SourceInfo
import app.comicly.core.SourceList
import app.comicly.core.SourceResults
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
    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 64)

    /** Change notifications. Emitted from core threads; collectors run in their own context. */
    val events: Flow<CoreEvent> = _events.asSharedFlow()

    init {
        core.subscribe(object : EventListener {
            override fun onEvent(event: CoreEvent) {
                _events.tryEmit(event)
            }
        })
    }

    val coreVersion: String by lazy { app.comicly.core.coreVersion() }

    private suspend fun <T> call(block: Core.() -> T): T = withContext(io) { core.block() }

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
    suspend fun sourceListings(sourceId: String): List<Listing> = call { sourceListings(sourceId) }
    suspend fun sourceFilters(sourceId: String): List<Filter> = call { sourceFilters(sourceId) }
    suspend fun browse(sourceId: String, listingId: String?, query: String?, filters: List<FilterValue>, page: Int): MangaPage =
        call { browse(sourceId, listingId, query, filters, page.toUInt()) }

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
    suspend fun mangaWithChapters(sourceId: String, key: String): MangaWithChapters = call { mangaWithChapters(sourceId, key) }
    suspend fun recordOpened(sourceId: String, key: String) = call { recordOpened(sourceId, key) }
    suspend fun history(limit: Int, offset: Int): List<HistoryEntry> = call { history(limit.toUInt(), offset.toUInt()) }
    suspend fun removeHistory(entryId: Long) = call { removeHistory(entryId) }
    suspend fun clearHistory() = call { clearHistory() }

    /** Synchronous and local: URL plus the source's headers for covers. */
    fun imageRequest(sourceId: String, url: String): ImageRequest = core.imageRequest(sourceId, url)
}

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
    // New core errors (e.g. Challenge in 0.2.8) fall back to a generic message until handled.
    else -> R.string.error_source
}

/** Message for any failure in a core call (core errors, or anything unexpected). */
@StringRes
fun Throwable.userMessageRes(): Int = (this as? CoreException)?.messageRes() ?: R.string.error_database
