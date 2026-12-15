package app.comicly.ui.settings

import android.os.Process
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.comicly.R
import app.comicly.data.DevSettings
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow
import app.comicly.ui.common.SwitchRow

/** Settings › Advanced in debug builds: developer options. The real Advanced page comes in M2. */
@Composable
fun AdvancedPage(onBack: (() -> Unit)?) {
    val context = LocalContext.current
    var demo by remember { mutableStateOf(DevSettings.demoSources(context)) }
    val opened = remember { demo }
    PageScaffold(title = stringResource(R.string.settings_advanced), onBack = onBack) {
        SettingsGroup(header = stringResource(R.string.dev_header), footer = stringResource(R.string.dev_footer)) {
            SwitchRow(
                title = stringResource(R.string.dev_demo_sources),
                subtitle = stringResource(R.string.dev_demo_sources_sub),
                checked = demo,
                onCheckedChange = {
                    demo = it
                    DevSettings.setDemoSources(context, it)
                },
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
        SettingsGroup {
            SettingsRow(title = stringResource(R.string.coming_in, "M2"), subtitle = stringResource(R.string.dev_rest), enabled = false)
        }
    }
}
