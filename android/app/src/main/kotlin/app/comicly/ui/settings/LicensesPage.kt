package app.comicly.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import app.comicly.R
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.common.PageScaffold
import app.comicly.ui.common.SettingsGroup
import app.comicly.ui.common.SettingsRow

private class Component(val name: String, val license: String, val url: String)

private val AppParts = listOf(
    Component("AndroidX, Jetpack Compose, WorkManager", "Apache-2.0", "https://developer.android.com/jetpack/androidx"),
    Component("Kotlin, kotlinx.coroutines", "Apache-2.0", "https://kotlinlang.org"),
    Component("Coil", "Apache-2.0", "https://github.com/coil-kt/coil"),
    Component("OkHttp, Okio", "Apache-2.0", "https://square.github.io/okhttp"),
    Component("LiteRT", "Apache-2.0", "https://ai.google.dev/edge/litert"),
    Component("Java Native Access (JNA)", "Apache-2.0", "https://github.com/java-native-access/jna"),
    Component("Material Symbols", "Apache-2.0", "https://fonts.google.com/icons"),
)

private val CoreParts = listOf(
    Component("UniFFI", "MPL-2.0", "https://github.com/mozilla/uniffi-rs"),
    Component("Wasmi", "Apache-2.0 / MIT", "https://github.com/wasmi-labs/wasmi"),
    Component("rusqlite, SQLite", "MIT, public domain", "https://github.com/rusqlite/rusqlite"),
    Component("reqwest, rustls", "Apache-2.0 / MIT", "https://github.com/seanmonstar/reqwest"),
)

private val Models = listOf(
    Component("Real-ESRGAN (animevideov3)", "BSD-3-Clause", "https://github.com/xinntao/Real-ESRGAN"),
    Component("Anime4K", "MIT", "https://github.com/bloc97/Anime4K"),
)

/** Settings › About › Open source licenses. A row opens the project's page, with its license text. */
@Composable
fun LicensesPage(onBack: (() -> Unit)?) {
    val uriHandler = LocalUriHandler.current
    val show = LocalShowMessage.current
    val noBrowser = stringResource(R.string.about_no_browser)
    @Composable
    fun Group(header: Int, parts: List<Component>) = SettingsGroup(header = stringResource(header)) {
        parts.forEach { part ->
            SettingsRow(
                title = part.name,
                subtitle = part.license,
                onClick = { runCatching { uriHandler.openUri(part.url) }.onFailure { show(noBrowser) } },
            )
        }
    }
    PageScaffold(title = stringResource(R.string.settings_licenses), onBack = onBack) {
        Group(R.string.licenses_app, AppParts)
        Group(R.string.licenses_core, CoreParts)
        Group(R.string.licenses_models, Models)
    }
}
