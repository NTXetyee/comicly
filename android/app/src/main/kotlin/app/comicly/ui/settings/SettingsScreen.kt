package app.comicly.ui.settings

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.comicly.R
import app.comicly.appupdate.UpdateLine
import app.comicly.devicesync.DeviceSyncPage
import app.comicly.ui.Destination
import app.comicly.ui.LocalAppearance
import app.comicly.ui.LocalWidthClass
import app.comicly.ui.OnTabReselected
import app.comicly.ui.WidthClass
import app.comicly.ui.backup.BackupsPage
import app.comicly.ui.browse.SourceListsPage
import app.comicly.ui.common.EmptyState
import app.comicly.ui.common.PillSearchField
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import app.comicly.ui.common.TopLevelScaffold
import app.comicly.ui.downloads.DownloadSettingsPage
import app.comicly.ui.reader.ReaderSettingsPage
import app.comicly.ui.tracking.LinkTitlesScreen
import app.comicly.ui.tracking.SyncCenterScreen
import app.comicly.ui.tracking.TrackerSettingsCard
import app.comicly.ui.tracking.TrackingSettingsPage
import app.comicly.ui.upscale.UpscalingSettingsPage
import kotlinx.coroutines.flow.MutableSharedFlow

/** Settings pages, in the order of the root list. */
enum class SettingsPage(
    val route: String,
    @StringRes val title: Int,
    @DrawableRes val icon: Int,
) {
    Appearance("appearance", R.string.settings_appearance, R.drawable.ic_palette),
    Library("library", R.string.settings_library, R.drawable.ic_collections_bookmark),
    Reader("reader", R.string.settings_reader, R.drawable.ic_menu_book),
    Upscaling("upscaling", R.string.settings_upscaling, R.drawable.ic_wand_stars),
    Downloads("downloads", R.string.settings_downloads, R.drawable.ic_download),
    Tracking("tracking", R.string.settings_tracking, R.drawable.ic_sync),
    SourceLists("source_lists", R.string.settings_source_lists, R.drawable.ic_list_alt),
    DeviceSync("device_sync", R.string.settings_device_sync, R.drawable.ic_devices),
    Backups("backups", R.string.settings_backups, R.drawable.ic_archive),
    Advanced("advanced", R.string.settings_advanced, R.drawable.ic_build),
    About("about", R.string.settings_about, R.drawable.ic_info),
    Licenses("licenses", R.string.settings_licenses, R.drawable.ic_code),
}

private const val ROUTE_ROOT = "root"
private const val ROUTE_FOLDERS = "folders"
private const val ROUTE_SYNC_CENTER = "sync_center"
private const val ROUTE_LINK_TITLES = "link_titles"

private val GeneralPages = listOf(SettingsPage.Appearance, SettingsPage.Library, SettingsPage.Reader, SettingsPage.Upscaling, SettingsPage.Downloads)
private val SyncPages = listOf(SettingsPage.Tracking, SettingsPage.SourceLists, SettingsPage.DeviceSync, SettingsPage.Backups)
private val OtherPages = listOf(SettingsPage.Advanced, SettingsPage.About)

/** T1. Phones: one pane with a back stack. Tablets (expanded width): list–detail. */
@Composable
fun SettingsScreen(openRequests: MutableSharedFlow<SettingsPage>? = null) {
    if (LocalWidthClass.current == WidthClass.Expanded) TwoPaneSettings(openRequests) else SinglePaneSettings(openRequests)
}

/** Opens pages asked for from other tabs ([app.comicly.ui.AppNavigator.openSettings]). */
@Composable
private fun OpenRequests(requests: MutableSharedFlow<SettingsPage>?, open: (SettingsPage) -> Unit) {
    if (requests == null) return
    LaunchedEffect(requests) {
        requests.collect {
            requests.resetReplayCache()
            open(it)
        }
    }
}

@Composable
private fun SinglePaneSettings(openRequests: MutableSharedFlow<SettingsPage>?) {
    val nav = rememberNavController()
    val rootScroll = rememberScrollState()
    OnTabReselected(Destination.Settings) {
        if (nav.previousBackStackEntry != null) nav.popBackStack(ROUTE_ROOT, inclusive = false) else rootScroll.animateScrollTo(0)
    }
    OpenRequests(openRequests) { page ->
        nav.navigate(page.route) {
            popUpTo(ROUTE_ROOT)
            launchSingleTop = true
        }
    }
    NavHost(nav, startDestination = ROUTE_ROOT) {
        composable(ROUTE_ROOT) {
            var query by rememberSaveable { mutableStateOf("") }
            TopLevelScaffold(
                title = stringResource(R.string.nav_settings),
                header = { PillSearchField(query, { query = it }, stringResource(R.string.settings_search)) },
            ) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rootScroll)
                        .padding(bottom = 24.dp),
                ) {
                    SettingsRootList(query = query, selected = null, onOpen = { nav.navigate(it.route) })
                }
            }
        }
        settingsPages(nav, showBackOnFirstLevel = true)
    }
}

@Composable
private fun TwoPaneSettings(openRequests: MutableSharedFlow<SettingsPage>?) {
    val nav = rememberNavController()
    var selected by rememberSaveable { mutableStateOf(SettingsPage.Appearance) }
    var query by rememberSaveable { mutableStateOf("") }
    val listScroll = rememberScrollState()
    OnTabReselected(Destination.Settings) {
        if (nav.previousBackStackEntry != null) nav.popBackStack(selected.route, inclusive = false) else listScroll.animateScrollTo(0)
    }
    val open: (SettingsPage) -> Unit = { page ->
        selected = page
        nav.navigate(page.route) {
            popUpTo(nav.graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
    OpenRequests(openRequests, open)
    Row(Modifier.fillMaxSize()) {
        Column(Modifier.width(400.dp).fillMaxHeight()) {
            TopAppBar(
                title = { Text(stringResource(R.string.nav_settings), modifier = Modifier.semantics { heading() }) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(listScroll)
                    .padding(bottom = 24.dp),
            ) {
                PillSearchField(query, { query = it }, stringResource(R.string.settings_search))
                SettingsRootList(query = query, selected = selected, onOpen = open)
            }
        }
        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.weight(1f)) {
            NavHost(nav, startDestination = SettingsPage.Appearance.route) {
                settingsPages(nav, showBackOnFirstLevel = false)
            }
        }
    }
}

private fun androidx.navigation.NavGraphBuilder.settingsPages(nav: NavHostController, showBackOnFirstLevel: Boolean) {
    val back: () -> Unit = { nav.popBackStack() }
    SettingsPage.entries.forEach { page ->
        composable(page.route) {
            val onBack = if (showBackOnFirstLevel) back else null
            when (page) {
                SettingsPage.Appearance -> AppearancePage(onBack)
                SettingsPage.Library -> LibrarySettingsPage(onBack, onEditFolders = { nav.navigate(ROUTE_FOLDERS) })
                SettingsPage.About -> AboutPage(onBack, onOpenLicenses = { nav.navigate(SettingsPage.Licenses.route) })
                SettingsPage.Reader -> ReaderSettingsPage(onBack)
                SettingsPage.Upscaling -> UpscalingSettingsPage(onBack)
                SettingsPage.Downloads -> DownloadSettingsPage(onBack)
                SettingsPage.Tracking -> TrackingSettingsPage(
                    onBack,
                    onOpenSyncCenter = { nav.navigate(ROUTE_SYNC_CENTER) },
                    onLinkTitles = { nav.navigate(ROUTE_LINK_TITLES) },
                )
                SettingsPage.SourceLists -> SourceListsPage(onBack)
                SettingsPage.DeviceSync -> DeviceSyncPage(onBack)
                SettingsPage.Backups -> BackupsPage(onBack)
                SettingsPage.Advanced -> AdvancedPage(onBack)
                SettingsPage.Licenses -> LicensesPage(back)
            }
        }
    }
    composable(ROUTE_FOLDERS) { EditFoldersPage(onBack = back) }
    composable(ROUTE_SYNC_CENTER) { SyncCenterScreen(onBack = back, onLinkTitles = { nav.navigate(ROUTE_LINK_TITLES) }) }
    composable(ROUTE_LINK_TITLES) { LinkTitlesScreen(onBack = back) }
}

/** The root list (T1): tracker card, incognito, then General / Sync & data / Other. */
@Composable
fun SettingsRootList(query: String, selected: SettingsPage?, onOpen: (SettingsPage) -> Unit) {
    @Composable
    fun PageRow(page: SettingsPage) = SettingsRow(
        title = stringResource(page.title),
        icon = page.icon,
        selected = page == selected,
        onClick = { onOpen(page) },
        modifier = Modifier.testTag("settings_${page.route}"),
    )

    val appearance = LocalAppearance.current
    val appearanceSettings = appearance?.settings?.collectAsStateWithLifecycle()?.value
    val q = query.trim()
    if (q.isNotEmpty()) {
        val all = GeneralPages + SyncPages + OtherPages
        val matches = all.filter { stringResource(it.title).contains(q, ignoreCase = true) }
        if (matches.isEmpty()) {
            EmptyState(
                icon = R.drawable.ic_search,
                title = stringResource(R.string.settings_no_results, q),
                text = "",
            )
        } else {
            SettingsGroup { matches.forEach { PageRow(it) } }
        }
        return
    }

    UpdateLine()
    TrackerSettingsCard(selected = selected == SettingsPage.Tracking, onClick = { onOpen(SettingsPage.Tracking) })
    SettingsGroup {
        SwitchRow(
            title = stringResource(R.string.settings_incognito),
            subtitle = stringResource(R.string.settings_incognito_sub),
            icon = R.drawable.ic_visibility_off,
            checked = appearanceSettings?.incognito ?: false,
            onCheckedChange = appearance?.let { vm -> { on: Boolean -> vm.update { it.copy(incognito = on) } } },
        )
    }
    SettingsGroup(header = stringResource(R.string.settings_general)) { GeneralPages.forEach { PageRow(it) } }
    SettingsGroup(header = stringResource(R.string.settings_sync_data)) { SyncPages.forEach { PageRow(it) } }
    SettingsGroup(header = stringResource(R.string.settings_other)) {
        OtherPages.forEach { PageRow(it) }
        // Donate is hidden until a payment platform is chosen (owner decision #2).
    }
}
