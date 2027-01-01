package app.comicly.ui.settings

import android.os.Process
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.comicly.BuildConfig
import app.comicly.R
import app.comicly.core.WebSession
import app.comicly.data.DevSettings
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.browser.clearBrowserCookies
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow
import kotlinx.coroutines.launch

/** Settings › Advanced: the sites a browser check (B6) was passed on, and developer options. */
@Composable
fun AdvancedPage(onBack: (() -> Unit)?) {
    val core = LocalCoreGateway.current
    val scope = rememberCoroutineScope()
    var sessions by remember { mutableStateOf<List<WebSession>?>(null) }
    LaunchedEffect(core) { sessions = runCatching { core.call { webSessions() } }.getOrNull() }
    PageScaffold(title = stringResource(R.string.settings_advanced), onBack = onBack) {
        val hosts = sessions?.map { it.host }?.sorted() ?: return@PageScaffold
        SettingsGroup(
            header = stringResource(R.string.advanced_checks),
            footer = stringResource(if (hosts.isEmpty()) R.string.advanced_checks_none_footer else R.string.advanced_checks_footer),
        ) {
            SettingsRow(
                title = stringResource(R.string.advanced_checks_sites),
                subtitle = hosts.joinToString(", ").ifEmpty { stringResource(R.string.advanced_checks_none) },
            )
            if (hosts.isNotEmpty()) {
                SettingsRow(
                    title = stringResource(R.string.advanced_clear_cookies),
                    tint = true,
                    onClick = {
                        scope.launch {
                            clearBrowserCookies()
                            runCatching { core.call { clearWebSessions(null) } }
                            sessions = runCatching { core.call { webSessions() } }.getOrDefault(emptyList())
                        }
                    },
                )
            }
        }
        if (BuildConfig.DEV_TOOLS) DeveloperGroup()
    }
}

/** Debug and test builds only. */
@Composable
private fun DeveloperGroup() {
    val context = LocalContext.current
    var demo by remember { mutableStateOf(DevSettings.demoSources(context)) }
    val opened = remember { demo }
    SettingsGroup(header = stringResource(R.string.dev_header), footer = stringResource(R.string.dev_footer)) {
        SwitchRow(
            title = stringResource(R.string.dev_demo_sources),
            subtitle = stringResource(R.string.dev_demo_sources_sub),
            checked = demo,
            onCheckedChange = {
                demo = it
                DevSettings.setDemoSources(context, it)
            },
            modifier = Modifier.testTag("dev_demo_sources"),
        )
        if (demo != opened) {
            SettingsRow(
                title = stringResource(R.string.dev_restart),
                tint = true,
                onClick = {
                    // The core is opened once at start; restart the process to apply.
                    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)
                    intent?.addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(intent)
                    Process.killProcess(Process.myPid())
                },
            )
        }
    }
}
