package ditto.ide

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import ditto.ide.code.CodeTheme

/** How a language's code shows inside another document as something other than code: a diagram's, as its picture. */
interface CodeBlockView {
    /** Reads ahead what [codes] show in [theme], off the UI thread as their document opens, within a time it sets itself. */
    fun prepare(codes: List<String>, theme: CodeTheme) {}

    /**
     * What [code] shows, as wide as it is given and as tall as it needs. A link in it goes to [onLink]. Where
     * the document is text being edited, that is by Ctrl+click, and [onEdit] puts the caret into the code: a press left
     * unconsumed does so by itself, one the view takes and then finds to be a click calls it. [corner] goes over its top
     * right corner (a button that copies the code), and [source] is the code as code, with that button of its own, for
     * where it cannot show otherwise.
     */
    @Composable
    fun Content(
        code: String, theme: CodeTheme, onEdit: (() -> Unit)?, onLink: (String) -> Unit, modifier: Modifier,
        corner: @Composable (Modifier) -> Unit, source: @Composable () -> Unit,
    )
}
