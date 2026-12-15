package app.comicly.ui.common

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.comicly.ui.Destination
import app.comicly.ui.OnTabReselected

/** Updates (L10) and Downloads (L11) are empty until M2. */
@Composable
fun SimpleEmptyTab(destination: Destination, @StringRes title: Int, @StringRes text: Int) {
    val scroll = rememberScrollState()
    OnTabReselected(destination) { scroll.animateScrollTo(0) }
    TopLevelScaffold(title = stringResource(destination.label)) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(scroll),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EmptyState(
                icon = destination.icon,
                title = stringResource(title),
                text = stringResource(text),
            )
        }
    }
}
