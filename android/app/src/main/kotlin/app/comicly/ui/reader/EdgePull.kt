package app.comicly.ui.reader

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Swiping on past the first or last page moves to the previous or next chapter. Only a swipe that
 * starts there counts: one that scrolled anything on its way to the end stops at the end. Letting
 * go after pulling further than [threshold] moves on.
 */
class EdgePull(
    private val threshold: Float,
    private val vertical: Boolean,
    /** 1 when pulling towards larger coordinates means going back (left to right, strips); -1 for right to left. */
    private val backSign: Float,
    /** Lets the zoomed strip use the leftover first; returns what it took. */
    private val before: (Float) -> Float = { 0f },
    private val onBack: () -> Unit,
    private val onForward: () -> Unit,
) : NestedScrollConnection {
    private var pulled = 0f
    private var scrolled = false

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput) return Offset.Zero
        val left = if (vertical) available.y else available.x
        val moved = if (vertical) consumed.y else consumed.x
        val taken = if (left != 0f) before(left) else 0f
        if (moved != 0f || taken != 0f) scrolled = true
        pulled += left - taken
        return if (vertical) Offset(0f, taken) else Offset(taken, 0f)
    }

    fun start() {
        pulled = 0f
        scrolled = false
    }

    fun release() {
        val back = if (scrolled) 0f else pulled * backSign
        pulled = 0f
        if (back > threshold) onBack() else if (back < -threshold) onForward()
    }
}

fun Modifier.edgePull(pull: EdgePull): Modifier = this
    .pointerInput(pull) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            pull.start()
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
            pull.release()
        }
    }
    .nestedScroll(pull)
