package app.comicly

import app.comicly.core.Theme
import app.comicly.data.OnboardingStep
import app.comicly.ui.onboarding.OnboardingViewModel
import app.comicly.ui.library.LibraryViewModel
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.settings.FolderDialog
import app.comicly.ui.settings.FoldersViewModel
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LibraryViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `All comes first, then the six tracker folders`() = runTest {
        val vm = LibraryViewModel(FakeCoreGateway())
        val tabs = vm.state.value.folders
        assertEquals(7, tabs.size)
        assertNull(tabs.first().id)
        assertEquals("Reading", tabs[1].name)
        assertTrue(vm.state.value.items.isEmpty())
        assertEquals(false, vm.state.value.loading)
    }

    @Test
    fun `folder row refreshes on FoldersChanged`() = runTest {
        val core = FakeCoreGateway()
        val vm = LibraryViewModel(core)
        core.createFolder("Weekend")
        assertEquals("Weekend", vm.state.value.folders.last().name)
    }

    @Test
    fun `hiding the All folder selects the first tracker folder`() = runTest {
        val core = FakeCoreGateway()
        val vm = LibraryViewModel(core)
        core.setSettings(core.settings().copy(showAllFolder = false))
        assertEquals(6, vm.state.value.folders.size)
        assertEquals(vm.state.value.folders.first().id, vm.state.value.selectedFolderId)
        assertTrue(vm.state.value.libraryEmpty)
    }

    @Test
    fun `deleting the selected folder falls back to All`() = runTest {
        val core = FakeCoreGateway()
        val vm = LibraryViewModel(core)
        val folder = core.createFolder("Weekend")
        vm.selectFolder(folder.id)
        assertEquals(folder.id, vm.state.value.selectedFolderId)
        core.deleteFolder(folder.id)
        assertNull(vm.state.value.selectedFolderId)
        assertEquals(0, vm.state.value.selectedIndex)
    }
}

class FoldersViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `splits tracker and custom folders`() = runTest {
        val core = FakeCoreGateway()
        core.createFolder("Favorites")
        val vm = FoldersViewModel(core)
        assertEquals(6, vm.state.value.trackerFolders.size)
        assertEquals(listOf("Favorites"), vm.state.value.customFolders.map { it.name })
    }

    @Test
    fun `create closes the dialog and lists the folder`() = runTest {
        val vm = FoldersViewModel(FakeCoreGateway())
        vm.startCreate()
        vm.confirm("Weekend")
        assertNull(vm.state.value.dialog)
        assertEquals(listOf("Weekend"), vm.state.value.customFolders.map { it.name })
    }

    @Test
    fun `blank and duplicate names keep the dialog open with the core's error`() = runTest {
        val vm = FoldersViewModel(FakeCoreGateway())
        vm.startCreate()
        vm.confirm("   ")
        assertEquals(FolderDialog.Create, vm.state.value.dialog)
        assertEquals(R.string.error_invalid_name, vm.state.value.dialogError)

        vm.confirm("reading")
        assertEquals(R.string.error_duplicate_name, vm.state.value.dialogError)
        vm.clearDialogError()
        assertNull(vm.state.value.dialogError)
    }

    @Test
    fun `rename and delete`() = runTest {
        val core = FakeCoreGateway()
        val folder = core.createFolder("Faves")
        val vm = FoldersViewModel(core)
        vm.startRename(folder)
        vm.confirm("Favorites")
        assertEquals("Favorites", vm.state.value.customFolders.single().name)

        vm.startDelete(vm.state.value.customFolders.single())
        vm.confirm()
        assertTrue(vm.state.value.customFolders.isEmpty())
        assertNull(vm.state.value.dialog)
    }

    @Test
    fun `reorder custom folders`() = runTest {
        val core = FakeCoreGateway()
        val a = core.createFolder("A")
        val b = core.createFolder("B")
        val vm = FoldersViewModel(core)
        vm.reorder(listOf(b.id, a.id))
        assertEquals(listOf("B", "A"), vm.state.value.customFolders.map { it.name })
        assertEquals(listOf("B", "A"), core.folders().drop(6).map { it.name })
    }

    @Test
    fun `locked tracker folder reports a message instead of a dialog error`() = runTest {
        val core = FakeCoreGateway()
        val vm = FoldersViewModel(core)
        vm.startDelete(vm.state.value.trackerFolders.first())
        vm.confirm()
        assertNull(vm.state.value.dialog)
        assertEquals(R.string.error_folder_locked, vm.state.value.message)
        vm.messageShown()
        assertNull(vm.state.value.message)
    }
}

class OnboardingViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `walks the pending steps and marks them done`() = runTest {
        val core = FakeCoreGateway()
        val vm = OnboardingViewModel(core)
        assertEquals(listOf(OnboardingStep.WELCOME, OnboardingStep.SOURCES), vm.state.value.steps)
        assertEquals(OnboardingStep.WELCOME, vm.state.value.current)
        vm.next()
        assertEquals(OnboardingStep.SOURCES, vm.state.value.current)
        vm.back()
        assertEquals(OnboardingStep.WELCOME, vm.state.value.current)
        vm.next()
        vm.skip()
        assertTrue(vm.state.value.finished)
        assertTrue(core.pendingOnboardingSteps().isEmpty())
        // A later launch sees nothing to do.
        assertTrue(OnboardingViewModel(core).state.value.finished)
    }
}

class AppearanceViewModelTest {
    @get:Rule val main = MainDispatcherRule()

    @Test
    fun `loads settings and writes theme changes to the core`() = runTest {
        val core = FakeCoreGateway()
        val vm = AppearanceViewModel(core)
        assertEquals(Theme.SYSTEM, vm.settings.value?.theme)
        vm.setTheme(Theme.LIGHT)
        assertEquals(Theme.LIGHT, core.settings.theme)
        assertEquals(Theme.LIGHT, vm.settings.value?.theme)
        vm.setTrueBlack(true)
        assertTrue(core.settings.trueBlack)
    }

    @Test
    fun `grid columns are clamped to 2-5 and unchanged values are not written`() = runTest {
        val core = FakeCoreGateway()
        val vm = AppearanceViewModel(core)
        vm.setGridColumns(9)
        assertEquals(5, core.settings.gridColumnsPortrait.toInt())
        val calls = core.setSettingsCalls
        vm.setGridColumns(5)
        assertEquals(calls, core.setSettingsCalls)
        vm.setGridColumns(1)
        assertEquals(2, core.settings.gridColumnsPortrait.toInt())
        vm.setGridColumnsLandscape(12)
        assertEquals(10, core.settings.gridColumnsLandscape.toInt())
    }

    @Test
    fun `generic update writes library options`() = runTest {
        val core = FakeCoreGateway()
        val vm = AppearanceViewModel(core)
        vm.update { it.copy(badgeUpscaled = true, incognito = true) }
        assertTrue(core.settings.badgeUpscaled)
        assertTrue(core.settings.incognito)
    }
}
