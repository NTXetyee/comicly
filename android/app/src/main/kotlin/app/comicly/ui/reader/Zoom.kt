package app.comicly.ui.reader

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Zoom and position of a page (or spread) that may be bigger than the screen: pinched, or because
 * of Settings › Scaling. All in pixels; [content] is the size at zoom 1.
 */
class ZoomState(private val rightToLeft: Boolean) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    private var content = Size.Zero
    private var viewport = Size.Zero
    private var fling: Job? = null

    val drawn: Size get() = content * scale
    val isZoomed: Boolean get() = scale > 1.01f

    /** New page or window size. Starts at the page's beginning: the top, on the side reading starts from. */
    fun layout(content: Size, viewport: Size) {
        if (content == this.content && viewport == this.viewport) return
        val same = this.content != Size.Zero && viewport == this.viewport && isZoomed
        this.content = content
        this.viewport = viewport
        if (same) offset = clampOffset(offset, drawn, viewport) else reset()
    }

    fun reset() {
        fling?.cancel()
        scale = 1f
        offset = clampOffset(Offset(if (rightToLeft) Float.NEGATIVE_INFINITY else 0f, 0f), content, viewport)
    }

    fun zoomBy(factor: Float, centroid: Offset) {
        fling?.cancel()
        val next = (scale * factor).coerceIn(1f, MAX_ZOOM)
        offset = clampOffset(zoomOffset(offset, centroid, next / scale), content * next, viewport)
        scale = next
    }

    /** Double tap: in at the finger, or back out. */
    fun toggle(at: Offset) = if (isZoomed) zoomBy(1f / scale, at) else zoomBy(DOUBLE_TAP_ZOOM, at)

    /** Moves by [delta] as far as the page goes; what's left over. */
    fun panBy(delta: Offset): Offset {
        val before = offset
        offset = clampOffset(before + delta, drawn, viewport)
        return delta - (offset - before)
    }

    /** Whether a drag in this direction moves the page (otherwise it turns it). */
    fun canPan(delta: Offset): Boolean {
        val moved = clampOffset(offset + delta, drawn, viewport) - offset
        return if (abs(delta.x) > abs(delta.y)) abs(moved.x) > 0.5f else abs(moved.y) > 0.5f
    }

    fun fling(scope: CoroutineScope, velocity: Velocity) {
        fling?.cancel()
        if (velocity == Velocity.Zero) return
        fling = scope.launch {
            var last = Offset.Zero
            AnimationState(
                typeConverter = Offset.VectorConverterForFling,
                initialValue = Offset.Zero,
                initialVelocity = Offset(velocity.x, velocity.y),
            ).animateDecay(exponentialDecay(frictionMultiplier = 2f)) {
                val step = value - last
                last = value
                // Stopped at the edge.
                if (step.getDistance() > 1f && panBy(step) == step) cancelAnimation()
            }
        }
    }

    /** Whether the page was sliding. */
    fun stopFling(): Boolean {
        val sliding = fling?.isActive == true
        fling?.cancel()
        return sliding
    }

    companion object {
        const val MAX_ZOOM = 5f
        const val DOUBLE_TAP_ZOOM = 2.2f
    }
}

private val Offset.Companion.VectorConverterForFling
    get() = androidx.compose.animation.core.TwoWayConverter<Offset, androidx.compose.animation.core.AnimationVector2D>(
        convertToVector = { androidx.compose.animation.core.AnimationVector2D(it.x, it.y) },
        convertFromVector = { Offset(it.v1, it.v2) },
    )

/**
 * Pinch to zoom, and drags that move a page bigger than the screen. A drag the page can't follow is
 * left alone, so the pager turns the page.
 */
suspend fun PointerInputScope.detectPageGestures(state: ZoomState, scope: CoroutineScope) = awaitEachGesture {
    val down = awaitFirstDown(requireUnconsumed = false)
    // A touch that stops a sliding page is only that: not also a tap that turns it.
    if (state.stopFling()) down.consume()
    val velocity = VelocityTracker()
    var moved = Offset.Zero
    var pinching = false
    var panning = false
    var refused = false
    while (true) {
        val event = awaitPointerEvent()
        val pressed = event.changes.filter { it.pressed }
        if (pressed.isEmpty()) break
        if (pressed.size > 1) {
            pinching = true
            val centroid = event.calculateCentroid()
            if (centroid != Offset.Unspecified) {
                state.zoomBy(event.calculateZoom(), centroid)
                state.panBy(event.calculatePan())
            }
            event.changes.forEach { it.consume() }
            velocity.resetTracking()
            continue
        }
        val change = pressed.first()
        val delta = change.positionChange()
        if (!panning && !pinching && !refused) {
            if (change.isConsumed) {
                refused = true
                continue
            }
            moved += delta
            if (moved.getDistance() < viewConfiguration.touchSlop) continue
            if (state.canPan(moved)) panning = true else refused = true
        }
        if (panning || pinching) {
            state.panBy(delta)
            velocity.addPosition(change.uptimeMillis, change.position)
            change.consume()
        }
    }
    if (panning) state.fling(scope, velocity.calculateVelocity())
}

/**
 * Taps on the reader. A tap on an [isEdge] spot counts at once; elsewhere it waits to see whether
 * it is a double tap. Taps on buttons, and ones that only stop a scroll, never arrive here.
 */
suspend fun PointerInputScope.detectReaderTaps(
    isEdge: (Offset) -> Boolean,
    onEdge: (Offset) -> Unit,
    onTap: () -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onLongPress: (Offset) -> Unit,
) = awaitEachGesture {
    val down = awaitFirstDown()
    val up = try {
        withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
    } catch (_: PointerEventTimeoutCancellationException) {
        onLongPress(down.position)
        // The rest of this touch must not also scroll or tap.
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
        return@awaitEachGesture
    } ?: return@awaitEachGesture
    up.consume()
    if (isEdge(up.position)) {
        onEdge(up.position)
        return@awaitEachGesture
    }
    val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown() }
    if (second == null) {
        onTap()
    } else {
        waitForUpOrCancellation()?.let {
            it.consume()
            onDoubleTap(it.position)
        }
    }
}
