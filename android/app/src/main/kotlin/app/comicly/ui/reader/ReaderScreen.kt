package app.comicly.ui.reader

import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsIgnoringVisibility
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.comicly.R
import app.comicly.core.ReadingMode
import app.comicly.core.TapZones
import app.comicly.data.DevicePrefs
import app.comicly.data.PageFiles
import app.comicly.ui.HardwareKeys
import app.comicly.ui.LocalCoreGateway
import app.comicly.ui.LocalShowMessage
import app.comicly.ui.ReaderRequest
import app.comicly.ui.common.AccentTextButton
import app.comicly.ui.common.chapterName
import app.comicly.ui.common.shortName
import app.comicly.ui.common.text
import app.comicly.ui.rememberShowMessage
import app.comicly.ui.upscale.currentUpscaler
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** The page cache; tests put one here that needs no network. */
val LocalPageFiles = staticCompositionLocalOf<PageFiles?> { null }

private enum class Pane { None, Settings, Chapters }

/**
 * The reader (R1–R5, R7). Tap the sides to turn, the middle for the bars; swipe turns too; in the
 * strip modes every tap toggles the bars. Pinch or double-tap zooms. Long-press opens the page's menu.
 */
@Composable
fun ReaderScreen(request: ReaderRequest, onClose: () -> Unit, onReturnToTitle: () -> Unit = onClose) {
    val core = LocalCoreGateway.current
    val context = LocalContext.current
    val files = LocalPageFiles.current ?: remember { PageFiles.of(context.applicationContext, core) }
    val upscaler = currentUpscaler()
    val vm: ReaderViewModel = viewModel {
        ReaderViewModel(
            core,
            request,
            files,
            createSavedStateHandle(),
            PageStore.bitmapBudget(context.applicationContext),
            upscaler = upscaler,
        )
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val close by rememberUpdatedState(if (state.toTitle) onReturnToTitle else onClose)
    LaunchedEffect(state.closed) { if (state.closed) close() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }
    BackHandler(enabled = !state.closed) { vm.close() }

    var bars by rememberSaveable { mutableStateOf(true) }
    var pane by rememberSaveable { mutableStateOf(Pane.None) }
    var menuPage by remember(state.generation) { mutableStateOf<Int?>(null) }
    var comparePage by remember(state.generation) { mutableStateOf<Int?>(null) }
    val comparing = comparePage != null
    val controls = remember { PageControlsHolder() }
    val snackbar = remember { SnackbarHostState() }
    val showMessage = rememberShowMessage(snackbar)
    val haptics = LocalHapticFeedback.current

    val settings = state.settings
    val hideBars: () -> Unit = { if (settings?.readerHideBars != false) bars = false }
    ReaderWindow(barsShown = bars && !comparing, keepScreenOn = settings?.readerKeepScreenOn ?: true)

    val window = LocalWindowInfo.current.containerSize
    val density = LocalDensity.current
    val roomForTwo = window.width > window.height && with(density) { window.height.toDp() } >= 600.dp
    LaunchedEffect(roomForTwo) { vm.setRoomForTwo(roomForTwo) }

    val rightToLeft = state.mode == ReadingMode.RIGHT_TO_LEFT
    val paged = state.mode.isPaged
    val volumeKeys = remember(pane) { DevicePrefs.volumeKeysTurnPages(context) }
    HardwareKeys { event ->
        if (comparing) return@HardwareKeys false
        val forward = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (volumeKeys) true else return@HardwareKeys false
            KeyEvent.KEYCODE_VOLUME_UP -> if (volumeKeys) false else return@HardwareKeys false
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_DPAD_DOWN -> true
            KeyEvent.KEYCODE_PAGE_UP, KeyEvent.KEYCODE_DPAD_UP -> false
            KeyEvent.KEYCODE_DPAD_RIGHT -> !(paged && rightToLeft)
            KeyEvent.KEYCODE_DPAD_LEFT -> paged && rightToLeft
            else -> return@HardwareKeys false
        }
        if (state.pages.isEmpty()) return@HardwareKeys false
        if (event.action == KeyEvent.ACTION_DOWN) controls.current?.run { if (forward) forward() else back() }
        true
    }

    val surround = surroundOf(settings?.readerBackground)
    val sidesTurn = paged && settings != null && settings.readerTapZones != TapZones.OFF
    // Which side goes forward: the left one in right to left, unless swapped.
    val leftIsForward = rightToLeft != (settings?.readerInvertTapZones ?: false)
    val taps by rememberUpdatedState(sidesTurn to leftIsForward)
    val showControls = stringResource(R.string.reader_show_controls)
    val actions = listOf(
        CustomAccessibilityAction(stringResource(R.string.reader_next_page)) { controls.current?.forward(); true },
        CustomAccessibilityAction(stringResource(R.string.reader_previous_page)) { controls.current?.back(); true },
        CustomAccessibilityAction(showControls) { bars = !bars; true },
        CustomAccessibilityAction(stringResource(R.string.reader_page_options)) { menuPage = vm.page.value; true },
    )
    CompositionLocalProvider(LocalContentColor provides surround.text, LocalShowMessage provides showMessage) {
        Box(
            Modifier
                .fillMaxSize()
                // Behind Compare there is nothing to reach.
                .then(if (comparing) Modifier.clearAndSetSemantics {} else Modifier)
                .background(surround.color)
                .testTag("reader")
                .pointerInput(Unit) {
                    detectReaderTaps(
                        isEdge = { taps.first && (it.x < size.width / 3f || it.x > size.width * 2 / 3f) },
                        onEdge = { controls.current?.run { if ((it.x < size.width / 2f) == taps.second) forward() else back() } },
                        onTap = { bars = !bars },
                        onDoubleTap = { controls.current?.zoomAt(it) },
                        onLongPress = { position ->
                            controls.current?.pageAt(position)?.takeIf { vm.store.load(it) is PageLoad.Ready }?.let {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menuPage = it
                            }
                        },
                    )
                }
                .semantics { customActions = actions },
        ) {
            val chapter = state.chapter
            val error = state.error
            when {
                error != null -> ReaderError(error.text(), surround, vm::retry)
                state.loading || chapter == null -> Loading(surround)
                else -> {
                    val next = rememberNext(state, vm)
                    val end: @Composable (Modifier) -> Unit = { modifier ->
                        ChapterEnd(chapter, next, surround, onContinue = vm::nextChapter, onReturn = vm::returnToTitle, modifier)
                    }
                    // Page 1 of the next chapter is another page, even when the chapter opens without a wait.
                    key(state.generation) {
                        if (paged) {
                            PagedReader(state, vm, controls, surround, hideBars, end)
                        } else {
                            StripReader(state, vm, controls, surround, hideBars, end)
                        }
                    }
                }
            }

            // A chapter that didn't load keeps the bars: they are the way out.
            val barsShown = bars || state.pages.isEmpty()
            Bar(barsShown, Modifier.align(Alignment.TopCenter)) {
                ReaderTopBar(state, onBack = vm::close, onChapters = { pane = Pane.Chapters }, onSettings = { pane = Pane.Settings })
            }
            Bar(barsShown && state.pages.isNotEmpty(), Modifier.align(Alignment.BottomCenter)) {
                ReaderBottomBar(state, vm, rightToLeft, controls)
            }
            if (!barsShown && chapter != null) {
                ReaderChip(chapter.shortName(LocalResources.current), vm, state.pages.size, Modifier.align(Alignment.BottomEnd))
            }
            SnackbarHost(
                snackbar,
                Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBarsIgnoringVisibility)
                    .padding(bottom = if (barsShown) 96.dp else 8.dp),
            )
        }

        when (pane) {
            Pane.None -> Unit
            Pane.Settings -> ReaderSettingsSheet(state, vm, onDismiss = { pane = Pane.None })
            Pane.Chapters -> ChaptersSheet(state, vm, onDismiss = { pane = Pane.None })
        }
        menuPage?.let { page -> PageMenu(page, state, vm, onCompare = { comparePage = page }, onDismiss = { menuPage = null }) }
        comparePage?.let { page ->
            // The original is on the left whatever the phone's language.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                CompareView(page, vm.store, state.upscale.model, onClose = { comparePage = null })
            }
        }
    }
    state.askCompleted?.let { CompletedDialog(state.mangaTitle, vm) }
}

/** System bars follow the reader's; the screen stays on. Both go back to normal when the reader closes. */
@Composable
private fun ReaderWindow(barsShown: Boolean, keepScreenOn: Boolean) {
    val view = LocalView.current
    val window = LocalActivity.current?.window
    LaunchedEffect(window, barsShown) {
        if (window == null) return@LaunchedEffect
        WindowCompat.getInsetsController(window, view).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (barsShown) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
        }
    }
    DisposableEffect(window) {
        onDispose { if (window != null) WindowCompat.getInsetsController(window, view).show(WindowInsetsCompat.Type.systemBars()) }
    }
    DisposableEffect(view, keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }
}

@Composable
private fun rememberNext(state: ReaderState, vm: ReaderViewModel): NextChapter? {
    val next = state.next ?: return null
    return produceState(NextChapter(next, downloaded = false, upscaled = 0), next.key, state.generation) {
        vm.chapterRows().firstOrNull { it.chapter.key == next.key }?.let { value = NextChapter(next, it.downloaded, it.upscaled) }
    }.value
}

@Composable
private fun Loading(surround: Surround) {
    var slow by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(300)
        slow = true
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        if (slow) CircularProgressIndicator(color = surround.accent)
    }
}

@Composable
private fun ReaderError(message: String, surround: Surround, onRetry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        Text(message, color = surround.text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        OutlinedButton(onClick = onRetry, colors = ButtonDefaults.outlinedButtonColors(contentColor = surround.accent)) { Text(stringResource(R.string.retry)) }
    }
}

@Composable
private fun Bar(shown: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(shown, modifier, enter = fadeIn(tween(120)), exit = fadeOut(tween(120))) { content() }
}

@Composable
private fun ReaderTopBar(state: ReaderState, onBack: () -> Unit, onChapters: () -> Unit, onSettings: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer, contentColor = colors.onSurface) {
        Row(
            Modifier
                .fillMaxWidth()
                // Taps between the buttons aren't for the page behind.
                .pointerInput(Unit) {}
                .windowInsetsPadding(
                    WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .padding(horizontal = 4.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.back)) }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(state.mangaTitle, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                state.chapter?.let {
                    Text(
                        chapterName(it),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (state.chapters.isNotEmpty()) {
                IconButton(onClick = onChapters) { Icon(painterResource(R.drawable.ic_list_alt), stringResource(R.string.reader_chapters)) }
            }
            IconButton(onClick = onSettings) { Icon(painterResource(R.drawable.ic_tune), stringResource(R.string.reader_settings)) }
        }
    }
}

/** Previous and next chapter around the page slider, laid out in reading direction. */
@Composable
private fun ReaderBottomBar(state: ReaderState, vm: ReaderViewModel, rightToLeft: Boolean, controls: PageControlsHolder) {
    val colors = MaterialTheme.colorScheme
    val page by vm.page.collectAsStateWithLifecycle()
    val count = state.pages.size
    var dragged by remember(state.generation) { mutableStateOf<Int?>(null) }
    val shown = dragged ?: page
    // The pages follow the thumb, a moment behind, so a quick drag doesn't load every page it passes.
    LaunchedEffect(dragged) {
        dragged?.let {
            delay(100)
            controls.current?.goTo(it)
        }
    }
    Box(
        Modifier
            .windowInsetsPadding(
                WindowInsets.systemBarsIgnoringVisibility.union(WindowInsets.displayCutout).only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
            )
            .padding(12.dp),
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides if (rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
            Surface(color = colors.surfaceContainer, contentColor = colors.onSurface, shape = RoundedCornerShape(32.dp), modifier = Modifier.widthIn(max = 640.dp)) {
                Row(Modifier.pointerInput(Unit) {}.padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = vm::previousChapter, enabled = state.previous != null) {
                        Icon(
                            painterResource(if (rightToLeft) R.drawable.ic_skip_next else R.drawable.ic_skip_previous),
                            stringResource(R.string.reader_previous_chapter),
                        )
                    }
                    Text("${shown + 1}", Modifier.widthIn(min = 32.dp), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    val label = stringResource(R.string.reader_slider)
                    val position = stringResource(R.string.reader_page_of, shown + 1, count)
                    Slider(
                        value = shown.toFloat(),
                        onValueChange = { dragged = it.roundToInt().coerceIn(0, count - 1) },
                        onValueChangeFinished = {
                            dragged?.let { controls.current?.goTo(it) }
                            dragged = null
                        },
                        valueRange = 0f..(count - 1).coerceAtLeast(1).toFloat(),
                        enabled = count > 1,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 4.dp)
                            .testTag("reader_slider")
                            .semantics {
                                contentDescription = label
                                stateDescription = position
                            },
                    )
                    Text("$count", Modifier.widthIn(min = 32.dp), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
                    IconButton(onClick = vm::nextChapter, enabled = state.next != null) {
                        Icon(
                            painterResource(if (rightToLeft) R.drawable.ic_skip_previous else R.drawable.ic_skip_next),
                            stringResource(R.string.reader_next_chapter),
                        )
                    }
                }
            }
        }
    }
}

/** While the bars are hidden: "Ch. 98 · 34%" (R2). */
@Composable
private fun ReaderChip(chapter: String, vm: ReaderViewModel, count: Int, modifier: Modifier) {
    if (count == 0) return
    val page by vm.page.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.surfaceContainer.copy(alpha = 0.85f),
        contentColor = colors.onSurface,
        shape = RoundedCornerShape(8.dp),
        modifier = modifier
            .windowInsetsPadding(WindowInsets.displayCutout)
            .padding(12.dp),
    ) {
        Text(
            stringResource(R.string.reader_chip, chapter, (100f * (page + 1) / count).roundToInt()),
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}

/** W5.5: leaving after the last page of the last chapter. */
@Composable
private fun CompletedDialog(title: String, vm: ReaderViewModel) {
    val tracker by produceState<String?>(null) { value = vm.trackerName() }
    val context = LocalContext.current
    val note = stringResource(R.string.reader_completed_never_note)
    AlertDialog(
        onDismissRequest = { vm.answerCompleted(false) },
        title = { Text(stringResource(R.string.reader_completed_title)) },
        text = {
            Text(
                tracker?.let { stringResource(R.string.reader_completed_text_tracker, title, it) }
                    ?: stringResource(R.string.reader_completed_text, title),
            )
        },
        confirmButton = { AccentTextButton(stringResource(R.string.reader_completed_yes), { vm.answerCompleted(true) }) },
        dismissButton = {
            AccentTextButton(
                stringResource(R.string.reader_completed_never),
                {
                    vm.stopAskingCompleted()
                    // The reader closes: a toast outlives it.
                    Toast.makeText(context, note, Toast.LENGTH_LONG).show()
                },
            )
            AccentTextButton(stringResource(R.string.reader_completed_no), { vm.answerCompleted(false) })
        },
    )
}
