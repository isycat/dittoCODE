package ditto.ide.code

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import ditto.ide.code.kotlin.KotlinFolding
import java.nio.file.Path
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Folding in the code editor: what folds, what a collapsed fold hides and shows, how the caret goes over it, the keys. */
@OptIn(InternalComposeUiApi::class)
class FoldingTest {
    private val text = """
        |import a.B
        |import a.C
        |
        |fun first() {
        |    val x = 1
        |    val y = 2
        |}
        |
        |fun second() {
        |    call({
        |        x
        |    }, {
        |        y
        |    })
        |}
        |""".trimMargin()

    private fun editor(): CodeEditor = CodeEditor(text, Language.forFile("x.kt")).also { it.folds.update(KotlinFolding.regions(text)) }

    private val view = object : KeyView {
        override val lineHeight = 16f
        override val linesInSight = 20

        override fun scrollBy(dx: Float, dy: Float) {}
    }

    private fun key(editor: CodeEditor, key: Key, ctrl: Boolean = true, shift: Boolean = false, alt: Boolean = false) =
        CodeKeys.handle(editor, KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl, isShiftPressed = shift, isAltPressed = alt), view, {}, null)

    @Test
    fun importsStartCollapsedAndAFoldKeepsItsStateWhenFoundAgain() {
        val editor = editor()
        val imports = editor.folds.all.first()
        assertEquals(Place(0, 7), imports.start)
        assertTrue(imports.collapsed, "imports start collapsed, as IntelliJ's defaults have them")
        val body = editor.folds.all.first { it.start == Place(3, 12) }
        assertFalse(body.collapsed)
        editor.folds.collapse(body)
        editor.folds.expand(imports)
        // Found again, as after an edit: each keeps how it was, and nothing starts collapsed again.
        editor.folds.update(KotlinFolding.regions(editor.text))
        assertTrue(editor.folds.all.first { it.start == Place(3, 12) }.collapsed)
        assertFalse(editor.folds.all.first().collapsed)
    }

    @Test
    fun aCollapsedFoldHidesItsLinesAndShowsOnOneRow() {
        val editor = editor()
        val body = editor.folds.all.first { it.start == Place(3, 12) }
        editor.folds.collapse(body)
        val rows = FoldRows(editor.buffer, LineRows(editor.buffer), editor.folds)
        // Line 0 shows the imports folded (lines 0 and 1 on one row); lines 3 to 6 are one row.
        assertTrue(rows.hidden(1) && rows.hidden(4) && rows.hidden(6))
        assertFalse(rows.hidden(3))
        assertEquals(editor.buffer.lineCount - 1 - 3, rows.total)
        assertEquals(rows.rowOf(3), rows.rowOf(6))
        assertEquals(3, rows.lineAt(rows.rowOf(3)))
        val folded = assertNotNull(rows.folded(3))
        assertEquals(listOf(3 to (0 to 12), 6 to (1 to 1)), folded.pieces.map { it.line to (it.from to it.to) })
        // Down from the line before goes onto the folded row, and on to the line after it.
        val onFold = rows.step(editor.buffer, Place(2, 0), 1, 0)
        assertEquals(Place(3, 0), onFold)
        assertEquals(7, rows.step(editor.buffer, onFold, 1, 0).line)
        // Right at the fold's start goes over it to its end, as over one character, and back.
        assertEquals(body.end, rows.horizontal(editor.buffer, body.start, right = true, word = false))
        assertEquals(body.start, rows.horizontal(editor.buffer, body.end, right = false, word = false))
        assertEquals(Place(6, 1), rows.end(editor.buffer, Place(3, 2)), "End goes to the folded row's end")
    }

    @Test
    fun twoFoldsOnOneLineShowAsOneRow() {
        val editor = editor()
        val lambdas = editor.folds.all.filter { it.placeholder == "{...}" && it.start.line in 9..11 && it.end.line in 11..13 }
        assertEquals(2, lambdas.size, "the two lambdas: ${editor.folds.all}")
        lambdas.forEach(editor.folds::collapse)
        val rows = FoldRows(editor.buffer, LineRows(editor.buffer), editor.folds)
        val folded = assertNotNull(rows.folded(9))
        assertEquals(13, folded.lastLine)
        assertEquals(3, folded.pieces.size)
    }

    @Test
    fun aCaretPutInsideOrAnEditInsideShowsTheFold() {
        val editor = editor()
        val body = editor.folds.all.first { it.start == Place(3, 12) }
        editor.folds.collapse(body)
        editor.selectOne(Place(4, 4))
        assertFalse(body.collapsed, "a caret inside shows it")
        editor.folds.collapse(body)
        editor.selectOne(Place(3, 12))
        assertTrue(body.collapsed, "a caret at its start leaves it")
        editor.change(EditKind.TYPING, listOf(CodeEditor.Replacement(Place(5, 4), Place(5, 4), "// ")), listOf(Selection(Place(3, 12))))
        assertFalse(body.collapsed, "an edit inside shows it")
        assertEquals(Place(6, 1), body.end, "and its ends moved with the text")
    }

    @Test
    fun textPutAtAFoldsEndsStaysOutsideAndReplacingItWholeTakesItAway() {
        val editor = editor()
        val body = editor.folds.all.first { it.start == Place(3, 12) }
        editor.folds.collapse(body)
        // Typed just after the fold's end: outside it, and it stays collapsed.
        editor.change(EditKind.TYPING, listOf(CodeEditor.Replacement(Place(6, 1), Place(6, 1), "\nval z = 3")), listOf(Selection(Place(7, 9))))
        assertTrue(body.collapsed)
        assertEquals(Place(6, 1), body.end, "what was typed after its end is not in it")
        // Typed just before its start: outside it too.
        editor.change(EditKind.TYPING, listOf(CodeEditor.Replacement(Place(3, 12), Place(3, 12), " ")), listOf(Selection(Place(3, 13))))
        assertEquals(Place(3, 13), body.start)
        assertTrue(body.collapsed)
        // Replaced whole, it goes.
        editor.change(EditKind.TYPING, listOf(CodeEditor.Replacement(body.start, body.end, "{}")), listOf(Selection(Place(3, 15))))
        assertTrue(body !in editor.folds.all)
    }

    @Test
    fun theRowsFollowTheTextBetweenFrames() {
        val editor = editor()
        val body = editor.folds.all.first { it.start == Place(3, 12) }
        editor.folds.collapse(body)
        val rows = FoldRows(editor.buffer, LineRows(editor.buffer), editor.folds)
        val before = rows.total
        // Lines added after the fold with nothing drawn between: the same rows answer for the text as it stands.
        editor.change(EditKind.PASTE, listOf(CodeEditor.Replacement(Place(7, 0), Place(7, 0), "a\nb\nc\n")), listOf(Selection(Place(10, 0))))
        assertEquals(before + 3, rows.total)
        assertEquals(editor.buffer.lineCount - 1, rows.lineAt(rows.total - 1))
        assertEquals(Place(7, 0), rows.step(editor.buffer, Place(3, 0), 1, 0))
    }

    @Test
    fun anotherLanguageLetsGoOfTheFolds() {
        val editor = editor()
        editor.language = Language.forFile("x.json")
        assertTrue(editor.folds.all.isEmpty())
    }

    @Test
    fun theKeysFoldAsIntelliJsDo() {
        val editor = editor()
        editor.selectOne(Place(4, 6))
        assertTrue(key(editor, Key.Minus))
        val body = editor.folds.all.first { it.start == Place(3, 12) }
        assertTrue(body.collapsed, "Ctrl+- collapses the fold the caret is in")
        assertEquals(Place(3, 12), editor.primary.caret, "the caret goes to where the fold shows")
        assertTrue(key(editor, Key.Equals))
        assertFalse(body.collapsed, "Ctrl+= expands it")
        editor.selectOne(Place(5, 4))
        assertTrue(key(editor, Key.Minus, shift = true))
        assertTrue(editor.folds.all.all { it.collapsed }, "Ctrl+Shift+- collapses every fold")
        assertEquals(Place(3, 12), editor.primary.caret, "a caret it hid goes to where its fold shows")
        assertTrue(key(editor, Key.NumPadAdd, shift = true))
        assertTrue(editor.folds.all.none { it.collapsed }, "Ctrl+Shift+ the pad's + expands them")
        // Ctrl+. folds a selection by hand, and unfolds it again.
        editor.selectOne(Place(7, 0), Place(9, 4))
        assertTrue(key(editor, Key.Period))
        val manual = editor.folds.all.first { it.manual }
        assertTrue(manual.collapsed && manual.placeholder == "...")
        editor.folds.update(KotlinFolding.regions(editor.text))
        assertTrue(editor.folds.all.any { it.manual }, "a fold by hand stays when the language's are found again")
        editor.selectOne(Place(7, 0))
        assertTrue(key(editor, Key.Period))
        assertTrue(editor.folds.all.none { it.manual })
    }

    @Test
    fun foldedCodeDrawsWithItsPlaceholders() {
        val captures = CodeScene.captures
        val source = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/conformance/FoldingEdges.kt").toFile().readText().replace("\r\n", "\n")
        val themes = Path.of(System.getProperty("user.dir")).resolve("src/jvmTest/resources/themes")
        val cases = listOf(
            "isycat" to JetBrainsSchemes.load(themes.resolve("isycat.icls"), CodeFont(listOf("Source Code Pro"), 13f, 1.2f)),
            "one-dark-pro" to VsCodeThemes.theme(VsCodeThemes.oneDarkPro()),
        )
        for ((name, theme) in cases) {
            val editor = CodeEditor(source, Language.forFile("x.kt"))
            CodeScene(editor, theme, width = 900, height = 520).use { scene ->
                // Folds are found off the interface's thread: drawn until they are in.
                scene.renderUntil("the folds found") { editor.folds.all.isNotEmpty() }
                var image = scene.render()
                editor.folds.all.first { it.placeholder == "{...}" && editor.buffer.line(it.start.line).contains("fun area") }.let(editor.folds::collapse)
                editor.folds.all.first { it.placeholder == "(...)" && editor.buffer.line(it.start.line).startsWith("class Shapes") }.let(editor.folds::collapse)
                editor.selectOne(Place(0, 0))
                repeat(3) { image = scene.render() }
                captures?.let { scene.save(image, it.resolve("folding-$name.png")) }
            }
        }
    }

    @Test
    fun foundMatchesAcrossSortedUnsortedDuplicatesNestedAndLongSpans() {
        val text = (0 until 200).joinToString("\n") { "line $it { body }" }
        val starts = lineStarts(text)
        val sortedRegions = listOf(
            FoldRegion(starts[0], starts[150] + 5, "outer"),
            FoldRegion(starts[0], starts[20] + 3, "same-start-inner"),
            FoldRegion(starts[0], starts[20] + 3, "duplicate-dropped"),
            FoldRegion(starts[3], starts[5] + 4, "short-span"),
            FoldRegion(starts[40], starts[199] + 6, "long-jump-span"),
        )
        val unsortedRegions = listOf(
            sortedRegions[4],
            sortedRegions[1],
            sortedRegions[3],
            sortedRegions[0],
            sortedRegions[2],
            FoldRegion(-1, 5, "invalid-neg"),
            FoldRegion(10, 10, "invalid-empty"),
            FoldRegion(10, text.length + 10, "invalid-oob"),
        )
        val buffer = TextBuffer(text)
        val a = Folds(buffer).also { it.update(it.found(text, sortedRegions)) }
        val b = Folds(buffer).also { it.update(it.found(text, unsortedRegions)) }
        assertEquals(4, a.all.size)
        assertEquals(a.all.map { Triple(it.start, it.end, it.placeholder) }, b.all.map { Triple(it.start, it.end, it.placeholder) })
        assertEquals(Place(0, 0), a.all[0].start)
        assertEquals(Place(150, 5), a.all[0].end)
        assertEquals(Place(40, 0), a.all[3].start)
        assertEquals(Place(199, 6), a.all[3].end)
    }
}
