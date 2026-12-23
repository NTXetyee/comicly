package app.comicly.ui.migration

import androidx.compose.runtime.Composable

/** M10 Change source for one title. [onMoved] gets the title's new source and key. */
@Composable
fun ChangeSourceSheet(titleId: Long, onDismiss: () -> Unit, onMoved: (sourceId: String, key: String) -> Unit) {
}
