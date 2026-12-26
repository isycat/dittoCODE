package ditto.ide.module

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.dp
import kotlin.coroutines.Continuation
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.startCoroutine
import toolkit.files.FilePath
import toolkit.ui.EditorPopup
import toolkit.ui.Label
import toolkit.ui.Theme

internal actual fun documentsDirectory(): FilePath = FilePath.of("/")

internal actual fun systemTrash(path: FilePath): Boolean = false

internal actual val productId: String get() = toolkit.files.Product.id

internal actual fun gitIgnoreOf(dir: FilePath): toolkit.files.GitIgnore? =
    atOnce { toolkit.files.GitIgnore.of(dir, files = ditto.ide.PageFiles) }

internal actual fun gitFilterWithin(visibility: toolkit.ui.FileVisibility, ignore: toolkit.files.GitIgnore?, within: FilePath): (name: String, directory: Boolean) -> Boolean =
    atOnce { visibility.filter(ignore).within(within) }

/** What [work] on the page's files answers: they are in its memory, so it never has to wait. */
private fun <T> atOnce(work: suspend () -> T): T {
    var answer: Result<T>? = null
    work.startCoroutine(Continuation(EmptyCoroutineContext) { answer = it })
    return checkNotNull(answer) { "The page's files kept a caller waiting" }.getOrThrow()
}

// A browser page has one window: the dialog is a layer of it, as the host frame's own (LayerWindows).
@Composable
internal actual fun ModuleDialog(title: String, onClose: () -> Unit, onPreviewKey: (KeyEvent) -> Boolean, content: @Composable (Modifier) -> Unit) {
    EditorPopup(
        onDismissRequest = onClose, alignment = Alignment.Center, focusable = true,
        onPreviewKeyEvent = { event -> onPreviewKey(event) || (event.type == KeyEventType.KeyDown && event.key == Key.Escape).also { if (it) onClose() } },
    ) {
        Column(Modifier.size(460.dp, 200.dp).background(Theme.colors.panel)) {
            Label(title, Modifier.fillMaxWidth().padding(start = 12.dp, top = 8.dp, bottom = 4.dp), style = Theme.type.label)
            content(Modifier.weight(1f).fillMaxWidth().background(Theme.colors.panel))
        }
    }
}

actual object FileClipboard {
    private var held: List<FilePath> = emptyList()

    actual fun copy(paths: List<FilePath>) {
        held = paths
    }

    actual fun paths(): List<FilePath> = held
}
