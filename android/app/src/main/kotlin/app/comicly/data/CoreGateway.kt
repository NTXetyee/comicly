package app.comicly.data

import androidx.annotation.StringRes
import app.comicly.R
import app.comicly.core.AppSettings
import app.comicly.core.Core
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.EventListener
import app.comicly.core.Folder
import app.comicly.core.LibraryItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * The app's only door to the Rust core. View models depend on this interface so they can be
 * unit-tested on the JVM with a fake; [RustCoreGateway] is the real implementation.
 *
 * All rules (folder validation, ordering, settings defaults) live in the core. This layer only
 * moves calls off the main thread and turns core events into a Flow.
 */
interface CoreGateway {
    /** Change notifications from the core. Collect on the main thread; they are already hopped. */
    val events: Flow<CoreEvent>
    val coreVersion: String

    suspend fun folders(): List<Folder>
    suspend fun createFolder(name: String): Folder
    suspend fun renameFolder(id: Long, name: String)
    suspend fun deleteFolder(id: Long)
    suspend fun library(folderId: Long?): List<LibraryItem>
    /** Count for the "All" folder. */
    suspend fun libraryCount(): Int
    /** New order of custom folders (every custom id once). */
    suspend fun reorderFolders(ids: List<Long>)
    suspend fun settings(): AppSettings
    suspend fun setSettings(settings: AppSettings)

    /** Onboarding steps still to show, in order. An existing user only gets steps added later. */
    suspend fun pendingOnboardingSteps(): List<OnboardingStep>
    suspend fun completeOnboardingStep(step: OnboardingStep)
}

/**
 * Onboarding steps (design O1–O6). Mirrors the core's `OnboardingStep` from 0.2.0; M3 adds
 * Tracker/FirstSync and M4 Upscaling, which the flow picks up without new screens wiring.
 */
enum class OnboardingStep { WELCOME, SOURCES }

/**
 * STUB until core 0.2.0 (`onboarding_state()` / `complete_onboarding_step()`): keeps completed
 * steps in memory only, so onboarding shows again after the app process restarts.
 */
class InMemoryOnboarding {
    private val completed = mutableSetOf<OnboardingStep>()
    fun pending(): List<OnboardingStep> = OnboardingStep.entries.filterNot { it in completed }
    fun complete(step: OnboardingStep) {
        completed += step
    }
}

class RustCoreGateway(
    private val core: Core,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : CoreGateway {
    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 64)
    override val events: Flow<CoreEvent> = _events.asSharedFlow()

    init {
        // Callbacks arrive on whatever thread made the mutating call; tryEmit never blocks and
        // collectors receive them in their own (main) context.
        core.subscribe(object : EventListener {
            override fun onEvent(event: CoreEvent) {
                _events.tryEmit(event)
            }
        })
    }

    override val coreVersion: String by lazy { app.comicly.core.coreVersion() }

    override suspend fun folders() = withContext(io) { core.folders() }
    override suspend fun createFolder(name: String) = withContext(io) { core.createFolder(name) }
    override suspend fun renameFolder(id: Long, name: String) = withContext(io) { core.renameFolder(id, name) }
    override suspend fun deleteFolder(id: Long) = withContext(io) { core.deleteFolder(id) }
    override suspend fun library(folderId: Long?) = withContext(io) { core.library(folderId) }
    override suspend fun libraryCount() = withContext(io) { core.libraryCount().toInt() }
    override suspend fun reorderFolders(ids: List<Long>) = withContext(io) { core.reorderFolders(ids) }
    override suspend fun settings() = withContext(io) { core.settings() }
    override suspend fun setSettings(settings: AppSettings) = withContext(io) { core.setSettings(settings) }

    // TODO(core 0.2.0): core.onboardingState().pendingSteps / core.completeOnboardingStep(step).
    private val onboarding = InMemoryOnboarding()
    override suspend fun pendingOnboardingSteps() = onboarding.pending()
    override suspend fun completeOnboardingStep(step: OnboardingStep) = onboarding.complete(step)
}

/** User-facing message for a core error. */
@StringRes
fun CoreException.messageRes(): Int = when (this) {
    is CoreException.InvalidName -> R.string.error_invalid_name
    is CoreException.DuplicateName -> R.string.error_duplicate_name
    is CoreException.FolderLocked -> R.string.error_folder_locked
    is CoreException.FolderNotFound -> R.string.error_folder_not_found
    is CoreException.Database -> R.string.error_database
}
