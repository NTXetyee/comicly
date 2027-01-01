package app.comicly.ui.browser

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.data.ChallengeGate
import app.comicly.data.CheckPage
import app.comicly.data.CheckPages
import app.comicly.data.CoreGateway
import app.comicly.data.WebSessionData
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.EmptyState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The check waiting for the user. Outlives a rotation, so the call that asked keeps waiting. */
class BrowserCheckViewModel(private val core: CoreGateway) : ViewModel() {
    class Request(val url: String) {
        val answer = CompletableDeferred<WebSessionData?>()
    }

    private val _request = MutableStateFlow<Request?>(null)
    val request: StateFlow<Request?> = _request.asStateFlow()

    private val handler: suspend (String) -> WebSessionData? = ::run

    init {
        core.browserCheck = handler
    }

    /** One at a time: [ChallengeGate] holds back the others. */
    @VisibleForTesting
    suspend fun run(url: String): WebSessionData? {
        val request = Request(url)
        _request.value = request
        try {
            return request.answer.await()
        } finally {
            _request.compareAndSet(request, null)
        }
    }

    fun finish(session: WebSessionData?) {
        _request.value?.answer?.complete(session)
    }

    override fun onCleared() {
        // The app opened again before this one was gone: the new one shows the checks now.
        if (core.browserCheck === handler) core.browserCheck = null
        finish(null)
    }
}

/**
 * B6 in-app browser. A source call that meets a browser check opens this over the app at the
 * challenged page. When a page loads without a challenge, or the user taps Done, the cookies for the
 * URL and the browser's own user agent go to the core and the call runs again. The user solves the
 * check; Comicly only passes on the session.
 */
@Composable
fun BrowserCheckHost() {
    val core = LocalCoreGateway.current
    val vm: BrowserCheckViewModel = viewModel { BrowserCheckViewModel(core) }
    val request by vm.request.collectAsStateWithLifecycle()
    request?.let { current ->
        Dialog(
            onDismissRequest = { vm.finish(null) },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnClickOutside = false),
        ) {
            BrowserCheckScreen(current.url, onDone = vm::finish)
        }
    }
}

@Composable
private fun BrowserCheckScreen(url: String, onDone: (WebSessionData?) -> Unit) {
    val context = LocalContext.current
    val host = remember(url) { ChallengeGate.hostOf(url) }
    // Android System WebView can be missing or mid-update; the constructor throws then.
    val web = remember(url) { runCatching { WebView(context) }.getOrNull() }
    DisposableEffect(web) {
        onDispose { web?.destroy() }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxSize().testTag("browser_check"),
        topBar = {
            TopAppBar(
                title = { Text(host, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { onDone(null) }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.cancel))
                    }
                },
                actions = {
                    if (web != null) {
                        IconButton(onClick = web::reload) {
                            Icon(painterResource(R.drawable.ic_refresh), contentDescription = stringResource(R.string.browser_reload))
                        }
                        AccentTextButton(stringResource(R.string.browser_done), onClick = { onDone(web.session(url)) })
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
            )
        },
    ) { padding ->
        if (web == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(
                    icon = R.drawable.ic_public,
                    title = stringResource(R.string.browser_missing_title),
                    text = stringResource(R.string.browser_missing_text),
                )
            }
            return@Scaffold
        }
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                stringResource(R.string.browser_hint, host),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            )
            AndroidView(
                factory = { web.apply { open(url, onPassed = { onDone(session(url)) }) } },
                modifier = Modifier.weight(1f).fillMaxWidth(),
            )
        }
    }
}

// Closes by itself once the site is there; whether the session works is the core's call on the retry.
@SuppressLint("SetJavaScriptEnabled") // Browser checks are JavaScript; the page is the site the user is reading from.
@VisibleForTesting
internal fun WebView.open(url: String, onPassed: () -> Unit) {
    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.setSupportMultipleWindows(false)
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    webViewClient = object : WebViewClient() {
        /** The main page's error status and whether it is a check, by address: they come before the page starts. */
        private var refusal: Triple<String, Int, Boolean>? = null
        private var offline = false
        private var frontPageTried = false
        private var done = false

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            request.url.scheme !in setOf("http", "https")

        override fun onPageStarted(view: WebView, page: String, favicon: android.graphics.Bitmap?) {
            offline = false
            if (refusal?.first != page.substringBefore('#')) refusal = null
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
            if (!request.isForMainFrame) return
            val mitigated = response.responseHeaders.orEmpty().any { (name, value) ->
                name.equals("cf-mitigated", ignoreCase = true) && value.contains("challenge", ignoreCase = true)
            }
            refusal = Triple(request.url.toString().substringBefore('#'), response.statusCode, mitigated)
        }

        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            if (request.isForMainFrame) offline = true
        }

        override fun onPageFinished(view: WebView, page: String) {
            if (done || offline) return
            val (status, mitigated) = refusal?.let { it.second to it.third } ?: (200 to false)
            // A passed check loads the same address again, and an ordinary answer isn't reported.
            refusal = null
            when (CheckPages.judge(status, view.title, mitigated)) {
                CheckPage.CHECK -> Unit
                CheckPage.PASSED -> {
                    done = true
                    onPassed()
                }
                CheckPage.NOT_A_PAGE -> if (!frontPageTried) {
                    frontPageTried = true
                    CheckPages.frontPage(url)?.let(view::loadUrl)
                }
            }
        }
    }
    loadUrl(url)
}

private fun WebView.session(url: String): WebSessionData {
    val manager = CookieManager.getInstance()
    manager.flush()
    val cookies = manager.getCookie(url).orEmpty().split(';').map { it.trim() }.filter { '=' in it }
    return WebSessionData(cookies, settings.userAgentString)
}

/** Forgets the cookies of every browser check (Settings › Advanced). */
fun clearBrowserCookies() {
    runCatching {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
}
