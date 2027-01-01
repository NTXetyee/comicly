package app.comicly.ui.onboarding

import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.backup.BackupImport
import app.comicly.backup.ImportState
import app.comicly.ui.backup.ImportActions
import app.comicly.ui.backup.ImportPanel
import app.comicly.ui.backup.rememberImportActions
import app.comicly.core.OnboardingStep
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.rememberShowMessage
import app.comicly.ui.browse.AddListField
import app.comicly.ui.browse.AvailableSourceRow
import app.comicly.ui.browse.BrowseViewModel
import app.comicly.ui.browse.InstallSummaryCard
import app.comicly.ui.browse.listProblem
import app.comicly.ui.browse.SourceIcon
import app.comicly.ui.browse.rememberSourceFilePicker
import androidx.compose.foundation.clickable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.MessageEffect
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.RowIcon
import app.comicly.ui.settings.AppLogo
import app.comicly.ui.theme.ComiclyTheme

/** First-launch setup (O1, O2, O4, O6), one step at a time; centered panel on wide screens. */
@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onBack: () -> Unit,
    onTrackerConnected: () -> Unit = {},
) {
    val importer = BackupImport.of(LocalCoreGateway.current)
    val import by importer.state.collectAsStateWithLifecycle()
    val step = state.current
    // An import on the welcome step ends before setup goes on.
    val waiting = step == OnboardingStep.WELCOME && import.working
    if (step == null && !state.showsFirstSync) return
    // A step's own name for Continue ("Continue with AniList", "Done").
    var continueLabel by remember(state.index) { mutableStateOf<String?>(null) }
    BackHandler(enabled = state.index > 0, onBack = onBack)
    val snackbar = remember { SnackbarHostState() }
    val showMessage = rememberShowMessage(snackbar)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { SnackbarHost(snackbar) },
        contentWindowInsets = WindowInsets(0),
    ) { padding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .fillMaxSize()
                    .padding(horizontal = 24.dp),
            ) {
                TopRow(state, step, !waiting, onBack, onSkip)
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp),
                ) {
                    CompositionLocalProvider(LocalShowMessage provides showMessage) {
                    when (step) {
                        null -> FirstSyncStep(onContinueLabel = { continueLabel = it })
                        OnboardingStep.WELCOME -> WelcomeStep(import, rememberImportActions(importer))
                        OnboardingStep.TRACKER -> TrackerStep({ continueLabel = it }, onTrackerConnected)
                        OnboardingStep.SOURCES -> SourcesStep()
                        OnboardingStep.UPSCALING -> UpscalingStep()
                    }
                    }
                }
                Column(Modifier.padding(bottom = 16.dp)) {
                    Button(onClick = onNext, enabled = !waiting, modifier = Modifier.fillMaxWidth().testTag("onboarding_next")) {
                        Text(continueLabel ?: stringResource(if (step == OnboardingStep.WELCOME) R.string.ob_get_started else R.string.ob_continue))
                    }
                }
            }
        }
    }
}

@Composable
private fun TopRow(state: OnboardingUiState, step: OnboardingStep?, canSkip: Boolean, onBack: () -> Unit, onSkip: () -> Unit) {
    val progress = stringResource(R.string.ob_progress, state.index + 1, state.pages)
    Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp)) {
            if (state.index > 0) {
                IconButton(onClick = onBack) {
                    Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.back))
                }
            }
        }
        Row(
            Modifier.weight(1f).semantics { contentDescription = progress },
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            repeat(state.pages) { i ->
                Box(
                    Modifier
                        .size(width = if (i == state.index) 20.dp else 8.dp, height = 8.dp)
                        .clip(CircleShape)
                        .background(if (i == state.index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }
        // The first sync has nothing to skip: it goes on either way.
        if (step != null) {
            AccentTextButton(
                stringResource(if (step == OnboardingStep.WELCOME) R.string.ob_skip else R.string.ob_later),
                onSkip,
                modifier = Modifier.testTag("onboarding_skip"),
                enabled = canSkip,
            )
        }
    }
}

@Composable
internal fun StepHeader(title: String, text: String) {
    Text(
        title,
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier.semantics { heading() },
    )
    Spacer(Modifier.height(8.dp))
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(24.dp))
}

@Composable
private fun WelcomeStep(import: ImportState, actions: ImportActions) {
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { AppLogo(96.dp) }
    StepHeader(stringResource(R.string.ob_welcome_title), stringResource(R.string.ob_welcome_text))
    Feature(R.drawable.ic_sync, R.string.ob_feat_tracker, R.string.ob_feat_tracker_sub)
    Feature(R.drawable.ic_wand_stars, R.string.ob_feat_upscale, R.string.ob_feat_upscale_sub)
    Feature(R.drawable.ic_list_alt, R.string.ob_feat_sources, R.string.ob_feat_sources_sub)
    Text(
        stringResource(R.string.ob_import),
        style = MaterialTheme.typography.titleSmall,
        color = ComiclyTheme.colors.accentText,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() },
    )
    ImportPanel(import, actions)
}

@Composable
private fun Feature(@DrawableRes icon: Int, title: Int, sub: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        RowIcon(icon)
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(sub), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * O4: Comicly ships with no sources and links to none (owner decision 21). Two ways in: add a
 * source list by URL, or install a source file. Lists the user adds show their sources to install.
 */
@Composable
private fun SourcesStep() {
    val core = LocalCoreGateway.current
    val vm: BrowseViewModel = viewModel { BrowseViewModel(core) }
    val state by vm.state.collectAsStateWithLifecycle()
    MessageEffect(state.message, vm::messageShown)
    var showUrl by rememberSaveable { mutableStateOf(false) }
    val pickFile = rememberSourceFilePicker(vm)
    StepHeader(stringResource(R.string.ob_sources_title), stringResource(R.string.ob_sources_text))

    OptionCard(R.drawable.ic_list_alt, R.string.ob_by_url, R.string.ob_by_url_sub, selected = showUrl, tag = "ob_list_url") { showUrl = !showUrl }
    if (showUrl) {
        Box(Modifier.padding(bottom = 10.dp).clip(RoundedCornerShape(24.dp))) {
            AddListField(
                busy = state.busy.isNotEmpty(),
                error = state.addListError?.let { stringResource(it) },
                onChange = vm::clearAddListError,
                onAdd = { url, clear -> vm.addList(url, clear) },
            )
        }
    }
    OptionCard(R.drawable.ic_download, R.string.file_install, R.string.file_install_sub, selected = false, tag = "ob_file", onClick = pickFile)
    state.installSummary?.let { InstallSummaryCard(it, vm::dismissInstallSummary, Modifier.padding(bottom = 10.dp)) }

    val all = state.installed + state.available
    state.lists.forEach { list ->
        SettingsGroup(header = list.name, footer = list.error?.let { listProblem(it) }) {
            val sources = all.filter { it.listUrl == list.url }.distinctBy { it.id }
            if (sources.isEmpty()) SettingsRow(title = stringResource(R.string.ob_list_empty), enabled = false)
            sources.forEach { source -> SourceInstallRow(source, state.busy, vm) }
        }
    }
    val sideloaded = state.installed.filter { it.listUrl == null }
    if (sideloaded.isNotEmpty()) {
        SettingsGroup(header = stringResource(R.string.browse_installed)) {
            sideloaded.forEach { source -> SourceInstallRow(source, state.busy, vm) }
        }
    }
}

@Composable
private fun SourceInstallRow(source: app.comicly.core.SourceInfo, busy: Set<String>, vm: BrowseViewModel) {
    if (source.installed) {
        SettingsRow(
            title = source.name,
            subtitle = stringResource(R.string.ob_installed),
            leading = { SourceIcon(source) },
            trailing = { Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = ComiclyTheme.colors.accentText) },
        )
    } else {
        AvailableSourceRow(source, busy = source.id in busy, onInstall = { vm.install(source.id) })
    }
}

@Composable
internal fun OptionCard(@DrawableRes icon: Int, title: Int, sub: Int, selected: Boolean, tag: String, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) ComiclyTheme.colors.accentText else colors.outlineVariant, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag(tag)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(sub), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
        }
    }
}
