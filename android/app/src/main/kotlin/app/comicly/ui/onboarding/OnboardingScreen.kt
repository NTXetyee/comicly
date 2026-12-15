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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.comicly.R
import app.comicly.data.OnboardingStep
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.RowIcon
import app.comicly.ui.settings.AppLogo
import app.comicly.ui.theme.ComiclyTheme
import kotlinx.coroutines.launch

/** O1 Welcome and O4 Sources, one step at a time; centered panel on wide screens. */
@Composable
fun OnboardingScreen(
    state: OnboardingUiState,
    onNext: () -> Unit,
    onSkip: () -> Unit,
    onBack: () -> Unit,
) {
    val step = state.current ?: return
    BackHandler(enabled = state.index > 0, onBack = onBack)
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val importComing = stringResource(R.string.import_coming)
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
                TopRow(state, step, onBack, onSkip)
                Column(
                    Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 16.dp),
                ) {
                    when (step) {
                        OnboardingStep.WELCOME -> WelcomeStep()
                        OnboardingStep.SOURCES -> SourcesStep()
                    }
                }
                Column(Modifier.padding(bottom = 16.dp)) {
                    Button(onClick = onNext, modifier = Modifier.fillMaxWidth().testTag("onboarding_next")) {
                        Text(stringResource(if (step == OnboardingStep.WELCOME) R.string.ob_get_started else R.string.ob_continue))
                    }
                    if (step == OnboardingStep.WELCOME) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { scope.launch { snackbar.currentSnackbarData?.dismiss(); snackbar.showSnackbar(importComing) } },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(stringResource(R.string.library_import_backup)) }
                        Text(
                            stringResource(R.string.ob_import_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TopRow(state: OnboardingUiState, step: OnboardingStep, onBack: () -> Unit, onSkip: () -> Unit) {
    val progress = stringResource(R.string.ob_progress, state.index + 1, state.steps.size)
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
            state.steps.indices.forEach { i ->
                Box(
                    Modifier
                        .size(width = if (i == state.index) 20.dp else 8.dp, height = 8.dp)
                        .clip(CircleShape)
                        .background(if (i == state.index) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                )
            }
        }
        AccentTextButton(
            stringResource(if (step == OnboardingStep.WELCOME) R.string.ob_skip else R.string.ob_later),
            onSkip,
            modifier = Modifier.testTag("onboarding_skip"),
        )
    }
}

@Composable
private fun StepHeader(title: String, text: String) {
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
private fun WelcomeStep() {
    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { AppLogo(96.dp) }
    StepHeader(stringResource(R.string.ob_welcome_title), stringResource(R.string.ob_welcome_text))
    Feature(R.drawable.ic_sync, R.string.ob_feat_tracker, R.string.ob_feat_tracker_sub)
    Feature(R.drawable.ic_wand_stars, R.string.ob_feat_upscale, R.string.ob_feat_upscale_sub)
    Feature(R.drawable.ic_list_alt, R.string.ob_feat_sources, R.string.ob_feat_sources_sub)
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

/** O4. STUB until core 0.2.0 brings source lists: options are shown but not connected. */
@Composable
private fun SourcesStep() {
    StepHeader(stringResource(R.string.ob_sources_title), stringResource(R.string.ob_sources_text))
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.tertiaryContainer)
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_info), contentDescription = null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
        Text(
            stringResource(R.string.ob_sources_stub),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
    Spacer(Modifier.height(16.dp))
    SourceOption(R.drawable.ic_list_alt, R.string.ob_official, R.string.ob_official_sub, selected = true)
    SourceOption(R.drawable.ic_explore, R.string.ob_comix, R.string.ob_comix_sub, selected = false, indent = true)
    SourceOption(R.drawable.ic_code, R.string.ob_by_url, R.string.ob_by_url_sub, selected = false)
}

@Composable
private fun SourceOption(@DrawableRes icon: Int, title: Int, sub: Int, selected: Boolean, indent: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = if (indent) 32.dp else 0.dp, bottom = 10.dp)
            .clip(RoundedCornerShape(16.dp))
            .border(if (selected) 2.dp else 1.dp, if (selected) ComiclyTheme.colors.accentText else colors.outlineVariant, RoundedCornerShape(16.dp))
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowIcon(icon)
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = colors.onSurface.copy(alpha = 0.6f))
            Text(stringResource(sub), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant.copy(alpha = 0.7f))
        }
    }
}
