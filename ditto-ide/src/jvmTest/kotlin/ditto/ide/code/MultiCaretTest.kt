package ditto.ide.code

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import ditto.ide.slang.SlangLanguage
import java.awt.event.KeyEvent.CTRL_DOWN_MASK
import java.awt.event.KeyEvent.VK_CONTROL
import java.awt.event.KeyEvent.VK_DOWN
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Many carets, keys and mouse as JetBrains IDEs bind them (the IntelliJ Platform's default keymap), behaving as its
 * editor actions do.
 */
@OptIn(InternalComposeUiApi::class)
class MultiCaretTest {
    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 20

        override fun scrollBy(dx: Float, dy: Float) {}
    }

    private fun press(editor: CodeEditor, key: Key, ctrl: Boolean = false, alt: Boolean = false, shift: Boolean = false) =
        CodeKeys.handle(editor, KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isAltPressed = alt, isShiftPressed = shift), view, {}, null)

    private fun up(editor: CodeEditor, key: Key, ctrl: Boolean = false) =
        CodeKeys.handle(editor, KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl), view, {}, null)

    /** Ctrl pressed, let go and pressed again, held. */
    private fun doubleCtrl(editor: CodeEditor) {
        press(editor, Key.CtrlLeft, ctrl = true)
        up(editor, Key.CtrlLeft)
        press(editor, Key.CtrlLeft, ctrl = true)
    }

    @Test
    fun altJSelectsTheWordThenItsNextWholeUsesThenSaysThereAreNoMore() {
        val editor = editor("fo|o foobar foo")
        press(editor, Key.J, alt = true)
        assertEquals("[foo] foobar foo", marked(editor))
        press(editor, Key.J, alt = true)
        assertEquals("[foo] foobar [foo]", marked(editor), "begun from a caret, whole words only")
        press(editor, Key.J, alt = true)
        assertEquals(CodeCarets.NOT_FOUND, editor.hint)
        assertEquals("[foo] foobar [foo]", marked(editor))
        // Again: from the top, where every one is already selected.
        press(editor, Key.J, alt = true)
        assertEquals(2, editor.selections.size)
        // Any other key puts the hint away.
        press(editor, Key.DirectionRight, shift = true)
        assertNull(editor.hint)
    }

    @Test
    fun altJFromASelectionMatchesInsideWordsAndKeepsTheCaretsSide() {
        val editor = editor("]foo[ foobar")
        press(editor, Key.J, alt = true)
        assertEquals("]foo[ ]foo[bar", marked(editor))
    }

    @Test
    fun altShiftJTakesBackTheNewestAndEscapeKeepsTheOldest() {
        val editor = editor("x + x| + x + x")
        repeat(4) { press(editor, Key.J, alt = true) }
        assertEquals("x + [x] + [x] + [x]", marked(editor))
        assertEquals(CodeCarets.NOT_FOUND, editor.hint, "none further")
        press(editor, Key.J, alt = true)
        assertEquals("[x] + [x] + [x] + [x]", marked(editor), "again, from the top")
        // The newest is the first, found from the top after the end.
        press(editor, Key.J, alt = true, shift = true)
        assertEquals("x + [x] + [x] + [x]", marked(editor))
        press(editor, Key.J, alt = true, shift = true)
        assertEquals("x + [x] + [x] + x", marked(editor))
        // Escape: the oldest caret alone, nothing selected; again, nothing left to do.
        press(editor, Key.Escape)
        assertEquals("x + x| + x + x", marked(editor))
        assertEquals(false, press(editor, Key.Escape))
    }

    @Test
    fun ctrlAltShiftJSelectsEveryUse() {
        val editor = editor("val a| = ab + a")
        press(editor, Key.J, ctrl = true, alt = true, shift = true)
        assertEquals("val [a] = ab + [a]", marked(editor))
    }

    @Test
    fun altShiftGPutsACaretAtTheEndOfEachLineSelected() {
        val editor = editor("a[b\ncd\nef\n]gh")
        press(editor, Key.G, alt = true, shift = true)
        assertEquals("ab|\ncd|\nef|\ngh", marked(editor))
    }

    @Test
    fun ctrlCtrlDownClonesAtTheColumnItBeganInAndUpTakesTheClonesBack() {
        val editor = editor("abcdef|\nab\nabcdefgh\nabcdefgh")
        doubleCtrl(editor)
        press(editor, Key.DirectionDown, ctrl = true)
        press(editor, Key.DirectionDown, ctrl = true)
        assertEquals("abcdef|\nab|\nabcdef|gh\nabcdefgh", marked(editor), "the column the first caret stood in is kept")
        press(editor, Key.DirectionUp, ctrl = true)
        assertEquals("abcdef|\nab|\nabcdefgh\nabcdefgh", marked(editor), "the other way takes the last clone back")
        up(editor, Key.CtrlLeft)
        // Ctrl alone again scrolls; no caret is cloned.
        press(editor, Key.DirectionDown, ctrl = true)
        assertEquals(2, editor.selections.size)
    }

    @Test
    fun ctrlCtrlClonesASelectionToTheNextLineLongEnoughToHoldIt() {
        val editor = editor("ab[cd]\nx\nabcdef")
        doubleCtrl(editor)
        press(editor, Key.DirectionDown, ctrl = true)
        assertEquals("ab[cd]\nx\nab[cd]ef", marked(editor))
    }

    @Test
    fun ctrlCtrlLeftAndRightSelectAsShiftDoes() {
        val editor = editor("ab|cd")
        doubleCtrl(editor)
        press(editor, Key.DirectionRight, ctrl = true)
        press(editor, Key.DirectionRight, ctrl = true)
        assertEquals("ab[cd]", marked(editor))
    }

    @Test
    fun columnSelectionModeSelectsARectangleWithShiftAndTheArrows() {
        val editor = editor("|abc\nd\nefg")
        press(editor, Key.Insert, alt = true, shift = true)
        assertEquals(true, editor.columnMode)
        press(editor, Key.DirectionDown, shift = true)
        press(editor, Key.DirectionDown, shift = true)
        press(editor, Key.DirectionRight, shift = true)
        press(editor, Key.DirectionRight, shift = true)
        assertEquals("[ab]c\n[d]\n[ef]g", marked(editor))
        CodeActions.type(editor, "x")
        assertEquals("x|c\nx|\nx|g", marked(editor))
        press(editor, Key.Insert, alt = true, shift = true)
        assertEquals(false, editor.columnMode)
    }

    @Test
    fun theMouseSelectsRectanglesAndAddsAndTakesAwayCarets() {
        val editor = CodeEditor("alpha beta\nab\ngamma delta\n", SlangLanguage)
        CodeScene(editor).use { scene ->
            scene.render()
            fun at(line: Int, column: Int): Offset = scene.layout.caretRect(Place(line, column)).let { Offset(it.left + 1f, it.center.y) }
            val cell = at(0, 2).x - at(0, 1).x
            // Alt and a drag: a rectangle, clipped to each line, its last row the primary one.
            scene.drag(at(0, 1), listOf(at(1, 3), at(2, 4)), alt = true)
            assertEquals(listOf(Selection(Place(0, 1), Place(0, 4)), Selection(Place(1, 1), Place(1, 2)), Selection(Place(2, 1), Place(2, 4))), editor.selections.map { Selection(it.anchor, it.caret) })
            assertEquals(2, editor.primaryIndex)
            // The middle button does the same with nothing held, and reaches past a short line's end.
            scene.drag(at(0, 6), listOf(Offset(at(1, 2).x + 6 * cell, at(1, 2).y)), middle = true)
            assertEquals(listOf(Selection(Place(0, 6), Place(0, 8)), Selection(Place(1, 2))), editor.selections.map { Selection(it.anchor, it.caret) })
            // Alt+Shift and a click adds a caret; on a caret, takes it away.
            scene.click(at(2, 0).x, at(2, 0).y)
            scene.drag(at(0, 2), alt = true, shift = true)
            assertEquals(listOf(Place(0, 2), Place(2, 0)), editor.selections.map { it.caret })
            scene.drag(at(2, 0), alt = true, shift = true)
            assertEquals(listOf(Place(0, 2)), editor.selections.map { it.caret })
            // Ctrl+Alt+Shift and a drag adds a rectangle to them.
            scene.drag(at(1, 0), listOf(at(2, 1)), ctrl = true, alt = true, shift = true)
            assertEquals(listOf(Place(0, 2), Place(1, 1), Place(2, 1)), editor.selections.map { it.caret })
            // Alt+Shift and a middle click: the rectangle from the primary caret to the click.
            scene.click(at(0, 1).x, at(0, 1).y)
            scene.drag(at(2, 3), middle = true, alt = true, shift = true)
            assertEquals(listOf(Selection(Place(0, 1), Place(0, 3)), Selection(Place(1, 1), Place(1, 2)), Selection(Place(2, 1), Place(2, 3))), editor.selections.map { Selection(it.anchor, it.caret) })
        }
    }

    /** With the middle button set to autoscroll (Preferences ▸ Code), a plain middle drag leaves the selection; Alt+Shift keeps its rectangle. */
    @Test
    fun theMiddleButtonSetToAutoscrollLeavesTheSelection() {
        val editor = CodeEditor("alpha beta\nab\ngamma delta\n", SlangLanguage)
        MiddleButton.autoscroll = true
        try {
            CodeScene(editor).use { scene ->
                scene.render()
                fun at(line: Int, column: Int): Offset = scene.layout.caretRect(Place(line, column)).let { Offset(it.left + 1f, it.center.y) }
                scene.click(at(0, 1).x, at(0, 1).y)
                scene.drag(at(0, 6), listOf(at(2, 8)), middle = true)
                assertEquals(listOf(Selection(Place(0, 1))), editor.selections.map { Selection(it.anchor, it.caret) })
                scene.drag(at(2, 3), middle = true, alt = true, shift = true)
                assertEquals(listOf(Selection(Place(0, 1), Place(0, 3)), Selection(Place(1, 1), Place(1, 2)), Selection(Place(2, 1), Place(2, 3))), editor.selections.map { Selection(it.anchor, it.caret) })
            }
        } finally {
            MiddleButton.autoscroll = false
        }
    }

    @Test
    fun aLanguageModuleMayChooseTheMiddleButtonForItsOwnEditors() {
        fun module(choice: Boolean?) = object : ditto.ide.LanguageModule(SlangLanguage) {
            override val middleButtonAutoscroll: Boolean? get() = choice
        }
        try {
            assertEquals(false, MiddleButton.autoscrollFor(module(null)))
            assertEquals(true, MiddleButton.autoscrollFor(module(true)))
            MiddleButton.autoscroll = true
            assertEquals(true, MiddleButton.autoscrollFor(module(null)))
            assertEquals(false, MiddleButton.autoscrollFor(module(false)))
            assertEquals(true, MiddleButton.autoscrollFor(null))
        } finally {
            MiddleButton.autoscroll = false
        }
    }

    /**
     * The guide's picture of a rectangle of columns typed into: written to `ditto.ide.docShots` where that is given,
     * else to the build's own directory.
     */
    @Test
    fun aRectangleOfColumnsTypesOnEveryRow() {
        val text = "val red = 1\nval green = 2\nval blue = 3\nval alpha = 4\n"
        val editor = CodeEditor(text, ditto.ide.code.languages.KotlinLanguage)
        CodeScene(editor, width = 560, height = 200, density = 2f).use { scene ->
            scene.render()
            fun at(line: Int, column: Int): Offset = scene.layout.caretRect(Place(line, column)).let { Offset(it.left + 1f, it.center.y) }
            scene.drag(at(0, 4), listOf(at(3, 4)), alt = true)
            scene.type("const ")
            scene.drag(at(0, 4), listOf(at(3, 9)), middle = true)
            scene.render()
            assertEquals("val const red = 1\nval const green = 2\nval const blue = 3\nval const alpha = 4\n", editor.text)
            assertEquals(4, editor.selections.size)
            val directory = System.getProperty("ditto.ide.docShots")?.let { java.nio.file.Path.of(it) } ?: java.nio.file.Path.of("build", "doc-shots")
            scene.save(scene.render(), directory.resolve("multi-caret.png"))
        }
    }

    @Test
    fun ctrlPressedTwiceInTheWindowClonesCarets() {
        val editor = CodeEditor("abc\nabc\nabc\n", SlangLanguage)
        CodeScene(editor).use { scene ->
            scene.press(VK_CONTROL, CTRL_DOWN_MASK)
            scene.release(VK_CONTROL)
            scene.press(VK_CONTROL, CTRL_DOWN_MASK)
            scene.key(VK_DOWN, CTRL_DOWN_MASK)
            scene.key(VK_DOWN, CTRL_DOWN_MASK)
            scene.release(VK_CONTROL)
            scene.render()
            assertEquals(listOf(Place(0, 0), Place(1, 0), Place(2, 0)), editor.selections.map { it.caret })
        }
    }

    // A text with its selections marked: `|` a caret alone, `[` a selection's anchor and `]` its caret.
    private fun editor(marked: String): CodeEditor {
        val text = StringBuilder()
        val anchors = ArrayList<Place>()
        val wanted = ArrayList<Selection>()
        var line = 0
        var column = 0
        var pending: Place? = null
        for (c in marked) {
            val here = Place(line, column)
            when (c) {
                '|' -> wanted += Selection(here)
                '[' -> if (pending != null && anchors.isEmpty()) { wanted += Selection(here, pending); pending = null } else anchors += here
                ']' -> if (anchors.isNotEmpty()) wanted += Selection(anchors.removeAt(anchors.lastIndex), here) else pending = here
                else -> {
                    text.append(c)
                    if (c == '\n') {
                        line++
                        column = 0
                    } else {
                        column++
                    }
                }
            }
        }
        val editor = CodeEditor(text.toString(), SlangLanguage)
        editor.select(wanted)
        return editor
    }

    private fun marked(editor: CodeEditor): String {
        val out = StringBuilder()
        val buffer = editor.buffer
        for (line in 0 until buffer.lineCount) {
            if (line > 0) out.append('\n')
            val text = buffer.line(line)
            for (column in 0..text.length) {
                val here = Place(line, column)
                for (s in editor.selections) {
                    when {
                        s.empty && s.caret == here -> out.append('|')
                        !s.empty && s.anchor == here -> out.append('[')
                        !s.empty && s.caret == here -> out.append(']')
                    }
                }
                if (column < text.length) out.append(text[column])
            }
        }
        return out.toString()
    }
}
