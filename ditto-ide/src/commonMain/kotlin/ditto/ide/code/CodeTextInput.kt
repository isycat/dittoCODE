package ditto.ide.code

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.BackspaceCommand
import androidx.compose.ui.text.input.CommitTextCommand
import androidx.compose.ui.text.input.DeleteAllCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextCommand
import androidx.compose.ui.text.input.DeleteSurroundingTextInCodePointsCommand
import androidx.compose.ui.text.input.EditCommand
import androidx.compose.ui.text.input.FinishComposingTextCommand
import androidx.compose.ui.text.input.MoveCursorCommand
import androidx.compose.ui.text.input.SetComposingRegionCommand
import androidx.compose.ui.text.input.SetComposingTextCommand
import androidx.compose.ui.text.input.SetSelectionCommand
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.math.max
import kotlin.math.min

/**
 * Reconciles platform IME [EditCommand] batches (mobile soft keyboards, browser contenteditable, CJK composition,
 * autocomplete/autocorrect) with [CodeEditor] without fighting auto-pairing or duplicating composed words.
 *
 * Exposes a bounded, line-aligned [TextFieldValue] window around the primary caret so synchronization stays O(1)
 * even on very large files while preserving surrounding context and leading newlines (so Backspace at column 0
 * works cleanly).
 */
internal class CodeImeBridge(
    val editor: CodeEditor,
    var onTyped: (String) -> Unit,
) {
    /** Active IME composing range in document coordinates, drawn underlined in [CodeView]; null when not composing. */
    var composingRange by mutableStateOf<Pair<Place, Place>?>(null)
        private set

    /**
     * Whether the platform has the text as it is now. A browser tells where its caret is some time after it moved: while
     * letters are typed faster than frames are drawn, that is where it was before the last ones, and no one moved it there.
     */
    var isTextSettled: () -> Boolean = { true }

    // Last window exposed to the platform IME so incoming window-relative offsets map back accurately.
    private var windowBase: Int = 0
    private var windowEnd: Int = 0

    fun clearComposition() {
        composingRange = null
    }

    /** Current bounded [TextFieldValue] snapshot for the platform IME. */
    fun textFieldValue(): TextFieldValue {
        // Read Compose states so snapshotFlow observers update when text or selection changes.
        editor.revision
        val primary = editor.primary
        val buffer = editor.buffer
        val total = buffer.length
        val anchorOff = buffer.offsetOf(primary.anchor)
        val caretOff = buffer.offsetOf(primary.caret)

        val base: Int
        val end: Int
        if (total <= MAX_WINDOW_CHARS) {
            base = 0
            end = total
        } else {
            val focusMin = min(anchorOff, caretOff)
            val focusMax = max(anchorOff, caretOff)
            val half = MAX_WINDOW_CHARS / 2
            val rawStart = (focusMin - half).coerceAtLeast(0)
            val rawEnd = (focusMax + half).coerceAtMost(total)
            // Align to line boundaries (keeping at least the previous line's newline before caret line 0).
            val startLine = buffer.placeOf(rawStart).line
            val endLine = buffer.placeOf(rawEnd).line
            base = buffer.offsetOf(Place(startLine, 0))
            end = buffer.offsetOf(Place(endLine, buffer.lineLength(endLine)))
        }
        windowBase = base
        windowEnd = end

        val rawWindowText = if (base == 0 && end == total) editor.text else buffer.text(buffer.placeOf(base), buffer.placeOf(end))
        // HTML contenteditable collapses a trailing newline at the end of a text node, pulling the caret onto the
        // previous line. Keep a trailing space strictly after the exposed selection so the final empty line survives.
        val windowText = if (rawWindowText.endsWith('\n')) "$rawWindowText " else rawWindowText
        val selStart = (anchorOff - base).coerceIn(0, rawWindowText.length)
        val selEnd = (caretOff - base).coerceIn(0, rawWindowText.length)
        val comp = composingRange?.let { (cStart, cEnd) ->
            val a = (buffer.offsetOf(cStart) - base).coerceIn(0, rawWindowText.length)
            val b = (buffer.offsetOf(cEnd) - base).coerceIn(0, rawWindowText.length)
            if (b > a) TextRange(a, b) else null
        }
        return TextFieldValue(text = windowText, selection = TextRange(selStart, selEnd), composition = comp)
    }

    /** Applies a batch of platform IME [EditCommand]s to [editor]. */
    fun applyCommands(commands: List<EditCommand>) {
        if (commands.isEmpty()) return
        if (editor.readOnly) {
            // Read-only editor still allows selection updates from the platform.
            for (cmd in commands) {
                if (cmd is SetSelectionCommand) applySelection(cmd.start, cmd.end)
            }
            return
        }

        // Capture a pending authoritative target range from a preceding SetSelectionCommand inside the same batch
        // (Web's NativeInputEventsProcessor emits [SetSelectionCommand(firstRange), CommitText/SetComposing/Backspace]).
        var i = 0
        while (i < commands.size) {
            val cmd = commands[i]
            val next = commands.getOrNull(i + 1)
            if (cmd is SetSelectionCommand && next != null && isTextMutating(next)) {
                val range = windowRangeToPlaces(cmd.start, cmd.end)
                applyMutatingCommand(next, targetRange = range)
                i += 2
                continue
            }
            when (cmd) {
                is SetSelectionCommand -> if (isTextSettled()) applySelection(cmd.start, cmd.end)
                is SetComposingRegionCommand -> {
                    val (a, b) = windowRangeToPlaces(cmd.start, cmd.end)
                    composingRange = if (a < b) a to b else null
                }
                is FinishComposingTextCommand -> composingRange = null
                is MoveCursorCommand -> moveCursor(cmd.amount)
                is DeleteAllCommand -> {
                    composingRange = null
                    editor.selectOne(Place.START, editor.buffer.end)
                    CodeActions.backspace(editor, word = false)
                }
                else -> applyMutatingCommand(cmd, targetRange = null)
            }
            i++
        }
    }

    private fun isTextMutating(cmd: EditCommand): Boolean = when (cmd) {
        is CommitTextCommand,
        is SetComposingTextCommand,
        is BackspaceCommand,
        is DeleteSurroundingTextCommand,
        is DeleteSurroundingTextInCodePointsCommand -> true
        else -> false
    }

    private fun windowOffsetToPlace(offsetInWindow: Int): Place {
        val docOff = (windowBase + offsetInWindow).coerceIn(0, editor.buffer.length)
        return editor.buffer.placeOf(docOff)
    }

    private fun windowRangeToPlaces(startInWindow: Int, endInWindow: Int): Pair<Place, Place> {
        val a = min(startInWindow, endInWindow)
        val b = max(startInWindow, endInWindow)
        return windowOffsetToPlace(a) to windowOffsetToPlace(b)
    }

    private fun applySelection(start: Int, end: Int) {
        val a = windowOffsetToPlace(start)
        val b = windowOffsetToPlace(end)
        // Moving selection outside composition finishes the composition.
        val comp = composingRange
        if (comp != null && (a < comp.first || b > comp.second)) {
            composingRange = null
        }
        editor.selectOne(a, b)
    }

    private fun moveCursor(amount: Int) {
        composingRange = null
        val buffer = editor.buffer
        val current = buffer.offsetOf(editor.primary.caret)
        val target = (current + amount).coerceIn(0, buffer.length)
        editor.selectOne(buffer.placeOf(target))
    }

    private fun applyMutatingCommand(cmd: EditCommand, targetRange: Pair<Place, Place>?) {
        when (cmd) {
            is SetComposingTextCommand -> applyComposingText(cmd.text, cmd.newCursorPosition, targetRange)
            is CommitTextCommand -> applyCommitText(cmd.text, cmd.newCursorPosition, targetRange)
            is BackspaceCommand -> applyBackspace(targetRange)
            is DeleteSurroundingTextCommand -> applyDeleteSurrounding(cmd.lengthBeforeCursor, cmd.lengthAfterCursor, targetRange)
            is DeleteSurroundingTextInCodePointsCommand -> applyDeleteSurrounding(cmd.lengthBeforeCursor, cmd.lengthAfterCursor, targetRange)
        }
    }

    private fun applyComposingText(raw: String, newCursorPosition: Int, targetRange: Pair<Place, Place>?) {
        val text = normalizeNewlines(raw)
        val activeComp = composingRange
        val (from, to) = when {
            activeComp != null -> activeComp
            targetRange != null -> targetRange
            else -> editor.primary.start to editor.primary.end
        }
        val startOff = editor.buffer.offsetOf(from)
        editor.replaceDirect(from, to, text, newCursorPosition)
        composingRange = if (text.isNotEmpty()) {
            editor.buffer.placeOf(startOff) to editor.buffer.placeOf(startOff + text.length)
        } else {
            null
        }
        // Notify completion when composing identifier/dot characters so suggestions update live while typing on mobile.
        val last = text.lastOrNull()
        if (last != null && (last.isLetterOrDigit() || last == '_' || last == '.')) {
            onTyped(last.toString())
        }
    }

    private fun applyCommitText(raw: String, newCursorPosition: Int, targetRange: Pair<Place, Place>?) {
        val text = normalizeNewlines(raw)
        val activeComp = composingRange
        composingRange = null

        // Single non-newline character typed directly (outside IME composition and not replacing a different browser range):
        // route through CodeActions.type so bracket/quote auto-pairing, step-over, and selection wrapping all work.
        val isDirectSingleChar = activeComp == null && text.length == 1 && text[0] != '\n' &&
            (targetRange == null || targetRange.first == targetRange.second ||
                (!editor.primary.empty && targetRange.first == editor.primary.start && targetRange.second == editor.primary.end))
        if (isDirectSingleChar) {
            editor.lastAction = null
            CodeActions.type(editor, text)
            onTyped(text)
            return
        }

        // If replacing an active composition or a non-empty browser target/selection range (e.g. mobile autocomplete
        // replacing "pri" -> "println"), replace directly without bracket/quote auto-pairing.
        val replacingRange: Pair<Place, Place>? = when {
            activeComp != null -> activeComp
            targetRange != null && targetRange.first != targetRange.second -> targetRange
            !editor.primary.empty -> editor.primary.start to editor.primary.end
            else -> null
        }

        if (replacingRange != null) {
            if ('\n' !in text) {
                editor.replaceDirect(replacingRange.first, replacingRange.second, text, newCursorPosition)
                if (text.isNotEmpty()) {
                    val last = text.last()
                    onTyped(if (text.length == 1) text else if (last.isLetterOrDigit() || last == '_' || last == '.') last.toString() else text)
                }
                return
            }
            // Multi-line replacement: clear target range first, then insert lines with indentation.
            editor.replaceDirect(replacingRange.first, replacingRange.second, "", 1)
            commitLines(text, allowAutoPair = false)
            return
        }

        // Do not overwrite editor.primary with a collapsed browser targetRange: contenteditable can report stale or
        // trailing-newline-clamped offsets, whereas CodeEditor.primary is authoritative.
        if (text.isEmpty()) return

        // Multi-character commit (paste, voice input, swipe-typed word, or newline): insert directly without mangling pairs.
        commitLines(text, allowAutoPair = false)
    }

    private fun commitLines(text: String, allowAutoPair: Boolean) {
        var start = 0
        for (idx in text.indices) {
            if (text[idx] == '\n') {
                if (idx > start) {
                    val piece = text.substring(start, idx)
                    if (allowAutoPair && piece.length == 1) CodeActions.type(editor, piece)
                    else editor.insertDirect(piece)
                }
                CodeActions.newLine(editor)
                start = idx + 1
            }
        }
        if (start < text.length) {
            val tail = text.substring(start)
            if (allowAutoPair && tail.length == 1) CodeActions.type(editor, tail)
            else editor.insertDirect(tail)
            onTyped(if (tail.length == 1) tail else tail.last().toString())
        }
    }

    private fun applyBackspace(targetRange: Pair<Place, Place>?) {
        val activeComp = composingRange
        if (activeComp != null) {
            val compStart = editor.buffer.offsetOf(activeComp.first)
            val compEnd = editor.buffer.offsetOf(activeComp.second)
            val caretOff = editor.buffer.offsetOf(editor.primary.caret)
            if (caretOff > compStart && caretOff <= compEnd) {
                val delFrom = editor.buffer.placeOf(caretOff - 1)
                val delTo = editor.buffer.placeOf(caretOff)
                editor.replaceDirect(delFrom, delTo, "", 1)
                val newEnd = compEnd - 1
                composingRange = if (newEnd > compStart) {
                    editor.buffer.placeOf(compStart) to editor.buffer.placeOf(newEnd)
                } else {
                    null
                }
                return
            }
            composingRange = null
        }

        if (targetRange != null && targetRange.first != targetRange.second) {
            val fromOff = editor.buffer.offsetOf(targetRange.first)
            val toOff = editor.buffer.offsetOf(targetRange.second)
            val span = toOff - fromOff
            val singleCharAtCaret = editor.primary.empty && targetRange.second == editor.primary.caret && span in 1..2
            // Browser deleteContentBackward sends a 1-char targetRange [caret-1, caret] for plain Backspace:
            // let CodeActions.backspace handle paired bracket/quote deletion and indent stops.
            // Only bypass CodeActions.backspace for wider ranges (e.g. mobile deleteWordBackward).
            if (!singleCharAtCaret && editor.primary.empty) {
                editor.replaceDirect(targetRange.first, targetRange.second, "", 1)
                return
            }
        }
        CodeActions.backspace(editor, word = false)
    }

    private fun applyDeleteSurrounding(before: Int, after: Int, targetRange: Pair<Place, Place>?) {
        composingRange = null
        if (targetRange != null) {
            editor.selectOne(targetRange.first, targetRange.second)
        }
        val buffer = editor.buffer
        val primary = editor.primary
        val startOff = (buffer.offsetOf(primary.start) - max(0, before)).coerceAtLeast(0)
        val endOff = (buffer.offsetOf(primary.end) + max(0, after)).coerceAtMost(buffer.length)
        if (endOff > startOff) {
            editor.replaceDirect(buffer.placeOf(startOff), buffer.placeOf(endOff), "", 1)
        }
    }

    private fun CodeEditor.insertDirect(text: String) {
        val p = primary
        replaceDirect(p.start, p.end, text, 1)
    }

    private fun CodeEditor.replaceDirect(from: Place, to: Place, text: String, newCursorPosition: Int) {
        val startOff = buffer.offsetOf(from)
        val targetCursorOff = if (newCursorPosition > 0) {
            startOff + text.length + (newCursorPosition - 1)
        } else {
            startOff + newCursorPosition
        }
        val safeStart = minOf(from, to)
        val safeEnd = maxOf(from, to)
        val newLength = buffer.length - (buffer.offsetOf(safeEnd) - buffer.offsetOf(safeStart)) + text.length
        val clampedCursor = targetCursorOff.coerceIn(0, newLength)
        change(EditKind.TYPING, listOf(CodeEditor.Replacement(safeStart, safeEnd, text)), listOf(Selection(safeStart)))
        selectOne(buffer.placeOf(clampedCursor))
    }

    private fun normalizeNewlines(raw: String): String =
        if ('\r' in raw) raw.replace("\r\n", "\n").replace('\r', '\n') else raw

    companion object {
        private const val MAX_WINDOW_CHARS = 4096
    }
}

/**
 * Connects [CodeView] to the platform's native/web text input service (IME, soft keyboard, composing text) where
 * supported. On desktop JVM/native this is a no-op because hardware key events go directly to [CodeKeys].
 */
internal expect fun Modifier.codeTextInput(
    bridge: CodeImeBridge,
    focused: Boolean,
    readOnly: Boolean,
    keyboardRequests: Int,
    focusedRectInRoot: () -> Rect?,
    fieldRectInRoot: () -> Rect?,
): Modifier

/** Pastes from the platform clipboard into [editor], supporting async browser clipboard read on Web. */
internal expect fun pasteFromPlatformClipboard(editor: CodeEditor, onDone: () -> Unit = {})
