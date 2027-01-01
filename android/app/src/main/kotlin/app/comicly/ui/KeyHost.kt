package app.comicly.ui

import android.view.KeyEvent
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState

/** An activity that lets the page on screen see hardware keys first (volume keys never reach a view). */
interface KeyHost {
    var keyHandler: ((KeyEvent) -> Boolean)?
}

/** While on screen, [handler] gets every hardware key; true when it used it. */
@Composable
fun HardwareKeys(handler: (KeyEvent) -> Boolean) {
    val host = LocalActivity.current as? KeyHost ?: return
    val latest by rememberUpdatedState(handler)
    DisposableEffect(host) {
        val mine: (KeyEvent) -> Boolean = { latest(it) }
        host.keyHandler = mine
        onDispose { if (host.keyHandler === mine) host.keyHandler = null }
    }
}
