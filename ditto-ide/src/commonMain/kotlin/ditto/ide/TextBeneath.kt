package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect

/** Where the views of a document show text, for what floats over them to stand back where it lies over some ([resting]). */
class TextBeneath {
    private val views = mutableStateListOf<(Rect) -> Boolean>()

    /** Whether text shows within [area], in the pixels of the window's content. What it reads tells when to ask again. */
    fun within(area: Rect): Boolean = views.any { it(area) }

    internal fun add(view: (Rect) -> Boolean) {
        views += view
    }

    internal fun remove(view: (Rect) -> Boolean) {
        views -= view
    }
}

/** The document's, where a view is drawn in one. */
val LocalTextBeneath = staticCompositionLocalOf<TextBeneath?> { null }

/**
 * Says of the view it is called in whether text shows [within] an area of the window's content, while it is drawn. It
 * reads what moves the text from state and changes none.
 */
@Composable
fun ShowsText(within: (Rect) -> Boolean) {
    val beneath = LocalTextBeneath.current ?: return
    val current by rememberUpdatedState(within)
    DisposableEffect(beneath) {
        val view: (Rect) -> Boolean = { current(it) }
        beneath.add(view)
        onDispose { beneath.remove(view) }
    }
}
