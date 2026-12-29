package app.comicly.upscale

/**
 * Whether something moves on the screen. A graphics chip finishes what it has begun before it draws, and a tile of
 * animevideov3 takes three refreshes of a fast screen; so between tiles it waits here until the page is still.
 */
object ScreenMotion {
    /** After the last movement. Between two flicks of a finger it isn't worth starting. */
    const val STILL_MS = 200L

    /** Longer, as a list elsewhere in the app slides on after the finger left; the reader says itself when it moves. */
    private const val TOUCH_MS = 400L

    @Volatile
    private var until = Long.MIN_VALUE

    private fun now() = System.nanoTime() / 1_000_000

    private fun hold(millis: Long) {
        until = maxOf(until, now() + millis)
    }

    /** A finger is on the screen or left it: what it starts comes next, and a tile that runs now ends before. */
    fun touched() = hold(TOUCH_MS)

    /** The reader's page moved, by a finger, by itself or by a turn. */
    fun moved() = hold(STILL_MS)

    val moving: Boolean get() = now() < until

    /** Waits until the screen is still; [check] may throw to give up. */
    inline fun waitUntilStill(check: () -> Unit) {
        while (moving) {
            check()
            Thread.sleep(8)
        }
    }

    /** For tests. */
    fun reset() {
        until = Long.MIN_VALUE
    }
}
