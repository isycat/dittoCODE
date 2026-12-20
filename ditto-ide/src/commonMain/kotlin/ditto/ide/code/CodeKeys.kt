package ditto.ide.code

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import toolkit.appshell.keys.KeyChord
import toolkit.appshell.keys.code

/**
 * A code editor's keys. Each is a command ([CodeKeyCommands]: moving and selecting, carets, lines, editing, folding,
 * wrapping, undo) with the keys VS Code and JetBrains IDEs share where they agree, and the editor's own where they do
 * not (Ctrl+D duplicates, as it duplicates entities). A host with a keymap answers them ([CodeEditor.keymapCommands]),
 * as the person has bound them, through [run]; an editor without one answers their defaults here. Besides them:
 *
 * | Keys | Do |
 * |-|-|
 * | Ctrl Ctrl+arrows, Home, End | Clone the carets up or down, extend the selections ([CodeCarets]), as JetBrains IDEs: a gesture, not a chord |
 * | F12, Ctrl+B, Ctrl+Enter | Go to the definition of the name at the caret, where the host does not answer it |
 */
/** What the key handler needs of the view an editor is shown in: line height, lines in sight, scrolling. */
interface KeyView {
    val lineHeight: Float
    val linesInSight: Int

    fun scrollBy(dx: Float, dy: Float)

    /**
     * Does command [id] this view's own way in [editor] (Markdown's live view breaks and joins its blocks so), saying
     * whether it did; where it did not, the command does what it does in any view.
     */
    fun command(editor: CodeEditor, id: String): Boolean = false
}

object CodeKeys {
    private val DOUBLE_CTRL = setOf(Key.DirectionUp, Key.DirectionDown, Key.DirectionLeft, Key.DirectionRight, Key.MoveHome, Key.MoveEnd)

    /**
     * Takes [event] in an editor shown in [state]: the double Ctrl gesture first, then [host] (a keymap's commands, the
     * host's own keys), then typing and the editor's commands where the host does not answer them.
     */
    fun handle(
        editor: CodeEditor, event: KeyEvent, state: KeyView, onTyped: (String) -> Unit, onGoTo: ((Place) -> Unit)?,
        host: (KeyEvent) -> Boolean = { false },
    ): Boolean {
        // Ctrl pressed twice and held: Up and Down clone the carets, Left, Right, Home and End extend the selections.
        if (editor.doubleCtrl.track(event) && event.key in DOUBLE_CTRL) {
            if (event.type != KeyEventType.KeyDown) return true
            editor.hint = null
            caretAction(editor) {
                when (event.key) {
                    Key.DirectionUp, Key.DirectionDown -> CodeCarets.cloneCarets(editor, above = event.key == Key.DirectionUp)
                    Key.MoveHome -> CodeActions.home(editor, extend = true)
                    Key.MoveEnd -> CodeActions.end(editor, extend = true)
                    else -> CodeActions.moveHorizontal(editor, right = event.key == Key.DirectionRight, word = false, extend = true)
                }
                if (editor.lastAction == null) editor.lastAction = CodeCarets.Action.EXTEND
            }
            return true
        }
        if (host(event)) return true
        // On the JVM, text typed comes as a key of its own (KEY_TYPED -> Unknown), after the key that made it.
        if (event.type == KeyEventType.Unknown) return typeText(editor, event, onTyped)
        if (event.type != KeyEventType.KeyDown || event.key in MODIFIERS) return false
        val ctrl = event.isCtrlPressed || event.isMetaPressed
        val altGraph = event.altGraph
        // The chord exactly: Ctrl+Alt is AltGr on many keyboards, which types, so the defaults keep off Ctrl+Alt and a letter
        // but for Ctrl+Alt+Shift+J, as IntelliJ's.
        val chord = KeyChord(event.key.code, control = ctrl && !altGraph, shift = event.isShiftPressed, alt = event.isAltPressed && !altGraph)
        val command = CodeKeyCommands.of(chord)
        // What the host's keymap answers is its, not these keys'.
        if (command != null && command.id !in editor.keymapCommands) return run(editor, command, state)
        // Any other key puts a hint away too, and ends a run of caret actions (IntelliJ's cloning).
        editor.hint = null
        caretAction(editor) {}
        if (command == null && onGoTo != null && CodeEditor.GO_TO_DEFINITION !in editor.keymapCommands) {
            val goes = when (event.key) {
                Key.F12 -> !ctrl && !event.isShiftPressed && !event.isAltPressed
                Key.B -> ctrl && !event.isShiftPressed && !event.isAltPressed
                Key.Enter, Key.NumPadEnter -> ctrl && !event.isShiftPressed && !event.isAltPressed
                else -> false
            }
            if (goes) {
                onGoTo(editor.primary.caret)
                return true
            }
        }
        // Native windows (Win32, X11, AppKit) carry the typed character on KeyDown itself, with no separate Unknown event.
        return typesOnKeyDown && typeText(editor, event, onTyped)
    }

    /** Inserts the character [event] types into [editor], telling [onTyped]; false where it types none or [editor] is read-only. */
    private fun typeText(editor: CodeEditor, event: KeyEvent, onTyped: (String) -> Unit): Boolean {
        val code = event.utf16CodePoint
        val shortcut = (event.isCtrlPressed && !event.isAltPressed) || event.isMetaPressed ||
            (!ditto.ide.Disk.mac && event.isAltPressed && !event.isCtrlPressed && !event.altGraph)
        if (code < 32 || code in 0x7F..0x9F || code in 0xFFF0..0xFFFF || shortcut || editor.readOnly) return false
        val text = codePointText(code)
        editor.lastAction = null
        CodeActions.type(editor, text)
        onTyped(text)
        return true
    }

    /**
     * Runs [command] in [editor], shown in [view] (null where it is shown in none): nothing where it does not apply now
     * or would write to a read-only editor. Whether it did anything, so that its key goes on where it did not.
     */
    fun run(editor: CodeEditor, command: CodeKeyCommand, view: KeyView?): Boolean {
        if (!applies(editor, command)) return false
        // Any key puts a hint away, and is the action the next reads as the one before it.
        editor.hint = null
        return caretAction(editor) {
            // Selecting with Shift, IntelliJ's clones carry on cloning after it.
            if (command.extends) editor.lastAction = CodeCarets.Action.EXTEND
            command.run(editor, view)
        }
    }

    /** Whether [command] can run in [editor] now. */
    fun applies(editor: CodeEditor, command: CodeKeyCommand): Boolean = !(command.writes && editor.readOnly) && command.applies(editor)

    /** Runs [action] with the caret action before it known to it, as the last action after it unless it says another. */
    private inline fun <T> caretAction(editor: CodeEditor, action: () -> T): T {
        editor.actionBefore = editor.lastAction
        editor.lastAction = null
        return action()
    }

    private val MODIFIERS = setOf(Key.CtrlLeft, Key.CtrlRight, Key.ShiftLeft, Key.ShiftRight, Key.AltLeft, Key.AltRight, Key.MetaLeft, Key.MetaRight)
}

/**
 * A modifier pressed, let go and pressed again, each within IntelliJ's 300 ms (`ModifierKeyDoubleClickHandler`), and
 * held: the keys pressed while it is held then act as that gesture's. Any other key, or another modifier, ends it.
 */
internal class DoubleModifier(private val left: Key = Key.CtrlLeft, private val right: Key = Key.CtrlRight) {
    private var firstPressed = false
    private var firstReleased = false
    private var secondPressed = false
    private var last = 0L

    /** Takes [event] in; true where it is a key pressed or let go while the gesture holds, for it to act on. */
    fun track(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown && event.type != KeyEventType.KeyUp) return false
        val now = event.millis
        if (event.key == left || event.key == right) {
            if (event.isShiftPressed || event.isAltPressed || event.isMetaPressed) return reset()
            if (firstPressed && now - last > 500) reset()
            if (firstPressed && now - last > 300) return reset()
            if (event.type == KeyEventType.KeyDown) {
                when {
                    !firstPressed -> {
                        reset()
                        firstPressed = true
                        last = now
                    }
                    firstReleased -> {
                        secondPressed = true
                        last = now
                    }
                    // Held, the key repeats; the press it began with stands.
                    else -> last = now
                }
            } else {
                if (firstPressed && !firstReleased && !secondPressed) {
                    firstReleased = true
                    last = now
                } else {
                    reset()
                }
            }
            return false
        }
        if (firstPressed && firstReleased && secondPressed && event.isCtrlPressed && !event.isShiftPressed && !event.isAltPressed && !event.isMetaPressed) return true
        if (event.type == KeyEventType.KeyDown) reset()
        return false
    }

    internal fun reset(): Boolean {
        firstPressed = false
        firstReleased = false
        secondPressed = false
        return false
    }
}
