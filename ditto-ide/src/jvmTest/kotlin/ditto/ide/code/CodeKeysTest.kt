package ditto.ide.code

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Keys of the code editor that hand off to its owner rather than edit. */
@OptIn(InternalComposeUiApi::class)
class CodeKeysTest {
    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 20

        override fun scrollBy(dx: Float, dy: Float) {}
    }

    @Test
    fun ctrlEnterGoesToTheDefinitionAsCtrlClickDoes() {
        val editor = CodeEditor("val a = 1\nval b = a\n", Language.forFile("x.kt"))
        editor.selectOne(Place(1, 8))
        val went = ArrayList<Place>()
        val ctrlEnter = KeyEvent(Key.Enter, KeyEventType.KeyDown, isCtrlPressed = true)
        assertTrue(CodeKeys.handle(editor, ctrlEnter, view, {}, { went += it }))
        assertEquals(listOf(Place(1, 8)), went)
        assertEquals("val a = 1\nval b = a\n", editor.text, "no line is added")
        // Enter alone still breaks the line.
        CodeKeys.handle(editor, KeyEvent(Key.Enter, KeyEventType.KeyDown), view, {}, { went += it })
        assertEquals(4, editor.text.lines().size, "Enter alone breaks the line")
        assertEquals(1, went.size)
    }

    @Test
    fun jvmTypesOnceOnKeyTypedAndNeverDuplicatesOnKeyDown() {
        val editor = CodeEditor("", Language.PLAIN)
        val typed = ArrayList<String>()
        // AWT sends KEY_PRESSED (KeyDown) with the char, then KEY_TYPED (Unknown) with the char.
        CodeKeys.handle(editor, KeyEvent(Key.A, KeyEventType.KeyDown, codePoint = 'a'.code), view, typed::add, null)
        assertEquals("", editor.text, "KeyDown alone does not type on the JVM")
        assertTrue(CodeKeys.handle(editor, KeyEvent(Key.Unknown, KeyEventType.Unknown, codePoint = 'a'.code), view, typed::add, null))
        assertEquals("a", editor.text)
        assertEquals(listOf("a"), typed)
    }

    @Test
    fun linesTextPlaceOfMatchesTextBufferPlaceOfAcrossBoundaries() {
        val sample = "abc\n\ndef\n"
        val buffer = TextBuffer(sample)
        val lines = LinesText(buffer.snapshot(), buffer.length)
        for (offset in -2..(buffer.length + 2)) {
            assertEquals(buffer.placeOf(offset), lines.placeOf(offset), "offset $offset")
        }
    }

    @Test
    fun doubleModifierStartsFreshAfterPauseBetween300And500Ms() {
        val editor = CodeEditor("a\nb\nc\n", Language.PLAIN)
        val doubleCtrl = editor.doubleCtrl
        // First tap at t=0..50ms, then wait 400ms (>300ms, <=500ms) before starting a real double-Ctrl tap at t=450, 500, 550ms.
        fun ctrl(type: KeyEventType, millis: Long, held: Boolean) = KeyEvent(
            Key.CtrlLeft,
            type,
            isCtrlPressed = held,
            nativeEvent = java.awt.event.KeyEvent(
                java.awt.Canvas(),
                if (type == KeyEventType.KeyDown) java.awt.event.KeyEvent.KEY_PRESSED else java.awt.event.KeyEvent.KEY_RELEASED,
                millis,
                if (held) java.awt.event.InputEvent.CTRL_DOWN_MASK else 0,
                java.awt.event.KeyEvent.VK_CONTROL,
                java.awt.event.KeyEvent.CHAR_UNDEFINED,
                java.awt.event.KeyEvent.KEY_LOCATION_LEFT,
            ),
        )
        fun down(millis: Long) = KeyEvent(
            Key.DirectionDown,
            KeyEventType.KeyDown,
            isCtrlPressed = true,
            nativeEvent = java.awt.event.KeyEvent(
                java.awt.Canvas(),
                java.awt.event.KeyEvent.KEY_PRESSED,
                millis,
                java.awt.event.InputEvent.CTRL_DOWN_MASK,
                java.awt.event.KeyEvent.VK_DOWN,
                java.awt.event.KeyEvent.CHAR_UNDEFINED,
            ),
        )
        doubleCtrl.track(ctrl(KeyEventType.KeyDown, 1000L, held = true))
        doubleCtrl.track(ctrl(KeyEventType.KeyUp, 1050L, held = false))
        // After 400ms pause, a real double-Ctrl tap must activate on the second press (not require a third press).
        doubleCtrl.track(ctrl(KeyEventType.KeyDown, 1450L, held = true))
        doubleCtrl.track(ctrl(KeyEventType.KeyUp, 1500L, held = false))
        doubleCtrl.track(ctrl(KeyEventType.KeyDown, 1550L, held = true))
        assertTrue(doubleCtrl.track(down(1580L)), "double-Ctrl after a 400ms pause activates on two presses")
        // And awtEventOrNull exposes AltGr on JVM KeyEvents.
        val altGr = KeyEvent(
            Key.Q,
            KeyEventType.KeyDown,
            isCtrlPressed = true,
            isAltPressed = true,
            nativeEvent = java.awt.event.KeyEvent(
                java.awt.Canvas(),
                java.awt.event.KeyEvent.KEY_PRESSED,
                2000L,
                java.awt.event.InputEvent.ALT_GRAPH_DOWN_MASK,
                java.awt.event.KeyEvent.VK_Q,
                '@',
            ),
        )
        assertTrue(altGr.altGraph, "AltGr is read from the underlying AWT KeyEvent")
        assertEquals(2000L, altGr.millis)
    }

    @Test
    fun semanticWindowKeepsStableBoundsWithHysteresis() {
        val window = SemanticWindow()
        val totalLines = SEMANTIC_LINES * 3
        // Initial window centers on caret line 3000 -> [2000, 3999].
        val initial = window.lines(totalLines, 3000)
        assertEquals(2000 to (2000 + SEMANTIC_LINES - 1), initial)
        // Moving within the safe interior keeps the exact same window without recentering.
        assertEquals(initial, window.lines(totalLines, 3001))
        assertEquals(initial, window.lines(totalLines, initial.first + SEMANTIC_LINE_MARGIN))
        assertEquals(initial, window.lines(totalLines, initial.second - SEMANTIC_LINE_MARGIN))
        // Crossing into the margin recenters around the new caret line.
        val shifted = window.lines(totalLines, initial.second - SEMANTIC_LINE_MARGIN + 1)
        assertTrue(shifted.first > initial.first, "crossing trailing margin recenters line window")

        // Char window hysteresis on a single huge line.
        val totalChars = SEMANTIC_CHARS * 3
        val initialStart = window.start(0, totalChars, 300_000)
        assertEquals(300_000 - SEMANTIC_CHARS / 2, initialStart)
        assertEquals(initialStart, window.start(0, totalChars, 300_001))
        assertEquals(initialStart, window.start(0, totalChars, initialStart + SEMANTIC_CHAR_MARGIN))
        assertEquals(initialStart, window.start(0, totalChars, initialStart + SEMANTIC_CHARS - SEMANTIC_CHAR_MARGIN))
        val shiftedStart = window.start(0, totalChars, initialStart + SEMANTIC_CHARS - SEMANTIC_CHAR_MARGIN + 1)
        assertTrue(shiftedStart > initialStart, "crossing trailing char margin recenters char window")
    }
}
