package app.comicly

import app.comicly.core.AppSettings
import app.comicly.core.CoverTapAction
import app.comicly.core.CoverTitle
import app.comicly.core.CoreEvent
import app.comicly.core.CoreException
import app.comicly.core.Folder
import app.comicly.core.FolderKind
import app.comicly.core.LibraryItem
import app.comicly.core.Theme
import app.comicly.data.CoreGateway
import app.comicly.data.InMemoryOnboarding
import app.comicly.data.OnboardingStep
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * In-memory stand-in for the Rust core with the same observable rules as its M0 tests
 * (tracker folders first and locked, custom folders A–Z, blank/duplicate names rejected).
 * Lets view models and UI run on the JVM without the native library.
 */
class FakeCoreGateway : CoreGateway {
    private val _events = MutableSharedFlow<CoreEvent>(extraBufferCapacity = 64)
    override val events: Flow<CoreEvent> = _events
    override val coreVersion = "0.1.0-test"

    private var nextId = 1L
    private val tracker = listOf(
        "reading" to "Reading", "planning" to "Plan to Read", "completed" to "Completed",
        "on_hold" to "On Hold", "dropped" to "Dropped", "rereading" to "Rereading",
    ).map { (key, name) -> Folder(nextId++, name, FolderKind.TRACKER_STATUS, key, 0u) }
    private val custom = mutableListOf<Folder>()
    var settings = AppSettings(
        theme = Theme.SYSTEM,
        trueBlack = false,
        gridColumnsPortrait = 3u,
        coverTitle = CoverTitle.ON_COVER,
        tapOnCover = CoverTapAction.OPEN_DETAILS,
    )
        private set
    var setSettingsCalls = 0
        private set

    override suspend fun folders(): List<Folder> = tracker + custom

    override suspend fun createFolder(name: String): Folder {
        val trimmed = validate(name, exceptId = null)
        val folder = Folder(nextId++, trimmed, FolderKind.CUSTOM, null, 0u)
        custom += folder
        _events.emit(CoreEvent.FOLDERS_CHANGED)
        return folder
    }

    override suspend fun renameFolder(id: Long, name: String) {
        if (tracker.any { it.id == id }) throw CoreException.FolderLocked("locked")
        val index = custom.indexOfFirst { it.id == id }
        if (index < 0) throw CoreException.FolderNotFound("not found")
        custom[index] = custom[index].copy(name = validate(name, exceptId = id))
        _events.emit(CoreEvent.FOLDERS_CHANGED)
    }

    override suspend fun deleteFolder(id: Long) {
        if (tracker.any { it.id == id }) throw CoreException.FolderLocked("locked")
        if (!custom.removeAll { it.id == id }) throw CoreException.FolderNotFound("not found")
        _events.emit(CoreEvent.FOLDERS_CHANGED)
    }

    override suspend fun library(folderId: Long?): List<LibraryItem> = emptyList()

    override suspend fun libraryCount(): Int = 0

    override suspend fun reorderFolders(ids: List<Long>) {
        if (ids.toSet() != custom.map { it.id }.toSet() || ids.size != custom.size) throw CoreException.FolderNotFound("ids")
        val byId = custom.associateBy { it.id }
        custom.clear(); custom += ids.map { byId.getValue(it) }
        _events.emit(CoreEvent.FOLDERS_CHANGED)
    }

    override suspend fun settings(): AppSettings = settings

    override suspend fun setSettings(settings: AppSettings) {
        setSettingsCalls++
        this.settings = settings
        _events.emit(CoreEvent.SETTINGS_CHANGED)
    }

    private val onboarding = InMemoryOnboarding()
    override suspend fun pendingOnboardingSteps() = onboarding.pending()
    override suspend fun completeOnboardingStep(step: OnboardingStep) = onboarding.complete(step)

    private fun validate(name: String, exceptId: Long?): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw CoreException.InvalidName("blank")
        if ((tracker + custom).any { it.id != exceptId && it.name.equals(trimmed, ignoreCase = true) }) {
            throw CoreException.DuplicateName("duplicate")
        }
        return trimmed
    }
}
