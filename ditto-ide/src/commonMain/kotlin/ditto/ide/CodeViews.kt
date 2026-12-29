package ditto.ide

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.IntOffset
import com.isycat.editormodule.ui.DocumentView
import ditto.ide.code.Place
import ditto.ide.code.SpellMarks

/**
 * What the code document's panel gives the views of its document (IDE-137): its keyboard focus, when to take the keys,
 * the keys the document hears first, its spelling and its context menu.
 */
class CodePanel(
    val documents: CodeDocuments,
    val document: CodeDocument,
    val focus: FocusRequester,
    val takeKeys: Int,
    val onKey: (KeyEvent) -> Boolean,
    val spelling: SpellMarks,
    val contextMenu: (Place, IntOffset) -> Unit,
    /** The document's Find, for a view that finds in the source ([CodeDocumentView.findsInSource]); null where there is none. */
    val find: FindState? = null,
)

/** The panel a view of a code document is drawn in. */
val LocalCodePanel = staticCompositionLocalOf<CodePanel> { error("a code document's view is drawn in its panel") }

/** A view of a code document, with what dittoCODE's panel asks of it beyond the host's [DocumentView]. */
interface CodeDocumentView : DocumentView {
    /**
     * Whether text is found in it with the source's Find (Ctrl+F), which then floats over it and selects in the
     * document's editor; a view with a find of its own draws it itself.
     */
    val findsInSource: Boolean get() = false

    /** The start of the [StatusPill] while it shows, in place of the caret's line and column; false where it says nothing. */
    @Composable
    fun Status(): Boolean = false

    /** Whether what floats over it ([Floats]) stands where the switch between the document's views does, which then goes. */
    val coversSwitch: Boolean get() = false

    /** What floats over it, and over the switch between the document's views, while it shows (a table's tools and its find). */
    @Composable
    fun BoxScope.Floats() {}
}
