package app.comicly

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.core.Theme
import app.comicly.data.AppLanguage
import app.comicly.downloads.DownloadNotificationPermission
import app.comicly.downloads.DownloadsLink
import app.comicly.files.OwnFiles
import app.comicly.ui.ComiclyApp
import app.comicly.ui.KeyHost
import app.comicly.ui.LocalAppearance
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.browser.BrowserCheckHost
import app.comicly.ui.common.EmptyState
import app.comicly.ui.onboarding.OnboardingScreen
import app.comicly.ui.onboarding.OnboardingViewModel
import app.comicly.ui.settings.AppearanceViewModel
import app.comicly.ui.theme.ComiclyTheme
import app.comicly.ui.theme.isDark
import app.comicly.upscale.ScreenMotion
import app.comicly.upscale.Upscaler

class MainActivity : ComponentActivity(), KeyHost {
    override var keyHandler: ((KeyEvent) -> Boolean)? = null

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    // Public in Activity; AndroidX only marks its own override as internal.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean = keyHandler?.invoke(event) == true || super.dispatchKeyEvent(event)

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        ScreenMotion.touched()
        return super.dispatchTouchEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as ComiclyApplication
        val core = app.core
        if (core != null) Upscaler.of(this).probeSoon()
        if (savedInstanceState == null) {
            DownloadsLink.handle(intent)
            core?.let { OwnFiles.handle(this, it, intent) }
        }
        // A tracker's sign-in page returns here (comicly://auth/…), also after Android ended the app.
        app.tracking?.handle(intent)
        setContent {
            if (core == null) {
                ComiclyTheme { CoreErrorScreen(app.coreError?.message.orEmpty()) }
            } else {
                CompositionLocalProvider(LocalCoreGateway provides core) { ComiclyRoot() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        DownloadsLink.handle(intent)
        (application as ComiclyApplication).core?.let { OwnFiles.handle(this, it, intent) }
        (application as ComiclyApplication).tracking?.handle(intent)
    }
}

/** Applies the core's theme settings live (CoreEvent.SettingsChanged) around the whole app. */
@Composable
fun ComiclyRoot() {
    val core = LocalCoreGateway.current
    val appearance: AppearanceViewModel = viewModel { AppearanceViewModel(core) }
    val settings by appearance.settings.collectAsStateWithLifecycle()
    val theme = settings?.theme ?: Theme.SYSTEM
    val dark = theme.isDark()

    val activity = LocalActivity.current as? ComponentActivity
    LaunchedEffect(activity, dark) {
        // System bar icons follow the app theme, not only the system's.
        val style = if (dark) {
            SystemBarStyle.dark(Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
        }
        activity?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }

    ComiclyTheme(theme = theme, trueBlack = settings?.trueBlack ?: false, accent = settings?.accentColor) {
        CompositionLocalProvider(LocalAppearance provides appearance) {
            val onboarding: OnboardingViewModel = viewModel { OnboardingViewModel(core) }
            val steps by onboarding.state.collectAsStateWithLifecycle()
            when {
                steps.loading -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {}
                !steps.finished -> OnboardingScreen(steps, onboarding::next, onboarding::skip, onboarding::back, onboarding::addFirstSync)
                else -> ComiclyApp()
            }
            BrowserCheckHost()
            DownloadNotificationPermission()
        }
    }
}

@Composable
private fun CoreErrorScreen(detail: String) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Box(contentAlignment = Alignment.Center) {
            EmptyState(
                icon = R.drawable.ic_collections_bookmark,
                title = stringResource(R.string.error_core_open),
                text = stringResource(R.string.error_core_open_text, detail),
            )
        }
    }
}
