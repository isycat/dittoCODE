package ditto.ide.table

import ditto.ide.code.codePointsIn
import ditto.ide.code.stepCodePoints
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.platform.PlatformTextInputModifierNode
import androidx.compose.ui.platform.establishTextInputSession
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.ImeOptions
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.TextEditingScope
import androidx.compose.ui.text.input.TextEditorState
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The table as a client of the system's input methods while it has the keyboard and no cell is being typed into:
 * text an input method composes (Japanese, Chinese, Korean; accents held down on macOS) shows in the caret's cell as it
 * is composed, and once committed starts typing into the cell with it, as a key typed does ([TableState.startEditing]),
 * so a spreadsheet's way of typing over a cell works in every language. The cell's own field takes over from there.
 * [caretCell] gives the caret's cell in the table's own pixels, where the input method puts its candidates.
 */
internal fun Modifier.tableInput(state: TableState, caretCell: () -> Rect?): Modifier = this then TableInputElement(state, caretCell)

private data class TableInputElement(val state: TableState, val caretCell: () -> Rect?) : ModifierNodeElement<TableInputNode>() {
    override fun create() = TableInputNode(state, caretCell)
    override fun update(node: TableInputNode) {
        node.state = state
        node.caretCell = caretCell
    }
}

private class TableInputNode(var state: TableState, var caretCell: () -> Rect?) :
    Modifier.Node(), PlatformTextInputModifierNode, FocusEventModifierNode, GlobalPositionAwareModifierNode {
    private var session: Job? = null
    private var coordinates: LayoutCoordinates? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        this.coordinates = coordinates
    }

    override fun onFocusEvent(focusState: FocusState) {
        if (focusState.isFocused) start() else stop()
    }

    private fun start() {
        if (session != null || !isAttached || state.editor.readOnly) return
        val job = coroutineScope.launch {
            establishTextInputSession { startInputMethod(TableInputRequest(state, ::caretInRoot)) }
        }
        session = job
        // Ended from elsewhere (another field took the input methods), it starts again the next time the table has the keys.
        job.invokeOnCompletion { if (session === job) session = null }
    }

    private fun stop() {
        val running = session ?: return
        running.cancel()
        session = null
        state.composing = ""
    }

    override fun onDetach() = stop()

    private fun caretInRoot(): Rect? {
        val at = coordinates?.takeIf { it.isAttached } ?: return null
        val cell = caretCell() ?: return null
        val topLeft = at.localToRoot(Offset(cell.left, cell.top))
        return Rect(topLeft, cell.size)
    }
}

/**
 * What the input method edits: the text being composed for the caret's cell. Composed text shows in the cell
 * ([TableState.composing]); text committed starts typing into the cell with it and leaves this empty again.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal class TableInputRequest(private val table: TableState, private val caret: () -> Rect?) : PlatformTextInputMethodRequest {
    private var text = ""
    private var selected = TextRange.Zero
    private var composed: TextRange? = null

    override val state: TextEditorState = object : TextEditorState {
        override val length: Int get() = text.length
        override fun get(index: Int): Char = text[index]
        override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = text.subSequence(startIndex, endIndex)
        override fun toString(): String = text
        override val text: String get() = this@TableInputRequest.text
        override val selection: TextRange get() = selected
        override val composition: TextRange? get() = composed
    }

    override val value: () -> TextFieldValue = { TextFieldValue(text, selected, composed) }
    override val imeOptions: ImeOptions = ImeOptions.Default
    override val onImeAction = null
    override val textLayoutResult = { null }
    override val focusedRectInRoot: () -> Rect? = caret
    override val textFieldRectInRoot: () -> Rect? = caret
    override val textClippingRectInRoot: () -> Rect? = caret
    override val unclippedTextOffsetInRoot: () -> Offset? = { caret()?.topLeft }

    override val onEditCommand: (List<EditCommand>) -> Unit = { commands ->
        for (command in commands) when (command) {
            is CommitTextCommand -> scope.commitText(command.text, command.newCursorPosition)
            is SetComposingTextCommand -> scope.setComposingText(command.text, command.newCursorPosition)
            is FinishComposingTextCommand -> scope.finishComposingText()
            else -> {}
        }
        edited()
    }

    override val editText: (block: TextEditingScope.() -> Unit) -> Unit = { block ->
        scope.block()
        edited()
    }

    private val scope = object : TextEditingScope {
        /** What composing or committing replaces: the text composed so far, or else what is selected. */
        private fun replaced(): TextRange = composed ?: selected

        private fun put(inserted: CharSequence): Int {
            val range = replaced()
            text = text.substring(0, range.min) + inserted + text.substring(range.max)
            return range.min
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int) {
            val at = put(text)
            composed = null
            selected = TextRange(at + text.length)
        }

        override fun setComposingText(text: CharSequence, newCursorPosition: Int) {
            val at = put(text)
            composed = if (text.isEmpty()) null else TextRange(at, at + text.length)
            selected = TextRange(at + text.length)
        }

        override fun finishComposingText() {
            composed = null
        }

        override fun setComposingRegion(start: Int, end: Int) {
            composed = if (start == end) null else TextRange(start.coerceIn(0, text.length), end.coerceIn(0, text.length))
        }

        override fun setSelection(start: Int, end: Int) {
            selected = TextRange(start.coerceIn(0, text.length), end.coerceIn(0, text.length))
        }

        override fun deleteSurroundingTextInCodePoints(lengthBeforeCursor: Int, lengthAfterCursor: Int) {
            val from = text.stepCodePoints(selected.min, -minOf(lengthBeforeCursor, text.codePointsIn(0, selected.min)))
            val to = text.stepCodePoints(selected.max, minOf(lengthAfterCursor, text.codePointsIn(selected.max, text.length)))
            text = text.substring(0, from) + text.substring(to)
            selected = TextRange(from)
            composed = null
        }
    }

    /** Text no longer composed is typed into the cell; what is still composed shows in it. */
    private fun edited() {
        if (composed == null && text.isNotEmpty()) {
            val typed = text
            text = ""
            selected = TextRange.Zero
            table.composing = ""
            table.startEditing(typed)
        } else {
            table.composing = if (composed == null) "" else text
        }
    }
}
