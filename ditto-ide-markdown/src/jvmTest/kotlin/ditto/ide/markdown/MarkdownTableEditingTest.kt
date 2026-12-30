package ditto.ide.markdown

import androidx.compose.ui.Modifier
import ditto.commonmark.ext.gfm.tables.TableBlock
import ditto.commonmark.node.Node
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeClipboard
import ditto.ide.code.CodeEditor
import ditto.ide.code.CodeScene
import ditto.ide.code.CodeTheme
import ditto.ide.code.VsCodeThemes
import java.awt.event.KeyEvent.CTRL_DOWN_MASK
import java.awt.event.KeyEvent.VK_BACK_SPACE
import java.awt.event.KeyEvent.VK_DELETE
import java.awt.event.KeyEvent.VK_END
import java.awt.event.KeyEvent.VK_ENTER
import java.awt.event.KeyEvent.VK_LEFT
import java.awt.event.KeyEvent.VK_RIGHT
import java.awt.event.KeyEvent.VK_TAB
import java.awt.event.KeyEvent.VK_X
import java.awt.event.KeyEvent.VK_Z
import kotlin.io.path.readText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.jupiter.api.Test

/** A table edited in the live view: its cells take what is typed and deleted, its pipes stay, and it stays drawn as a table (CODE-8). */
class MarkdownTableEditingTest {
    private val theme: CodeTheme by lazy { VsCodeThemes.fromSettings(Fixtures.editor.resolve("themes/green.vscode-settings.jsonc").readText(), "green", "test", install = null) }

    /** The live view in use: [does] acts, [reads] says what the text is then, `^` at the caret or at both ends of the selection. */
    private inner class Live(val editor: CodeEditor, val scene: CodeScene) {
        fun key(code: Int, modifiers: Int = 0) = scene.key(code, modifiers).also { scene.frames(2) }
        fun type(text: String) = scene.type(text).also { scene.frames(2) }
        fun paste(text: String) {
            editor.clipboard = object : CodeClipboard { override var text: String? = text }
            CodeActions.paste(editor)
            scene.frames(2)
        }

        fun reads(marked: String, drawn: Boolean = true) {
            val from = editor.buffer.offsetOf(editor.primary.start)
            val to = editor.buffer.offsetOf(editor.primary.end)
            val text = StringBuilder(editor.text).insert(to, "^")
            if (from != to) text.insert(from, "^")
            assertEquals(marked, text.toString())
            if (drawn) for (entry in (editor.rows as LiveState).entries) for (table in tables(entry.node)) assertFalse((editor.rows as LiveState).showsSource(table, entry.shift), "drawn as a table: $marked")
        }

        private fun tables(node: Node): List<Node> = if (node is TableBlock) listOf(node) else generateSequence(node.firstChild) { it.next }.flatMap { tables(it) }.toList()
    }

    /** [marked] in the live view, `^` where the caret is, or at both ends of the selection. */
    private fun live(marked: String, use: Live.() -> Unit) {
        val from = marked.indexOf('^')
        val to = marked.lastIndexOf('^').let { if (it > from) it - 1 else it }
        val editor = CodeEditor(marked.replace("^", ""), MarkdownLanguage)
        editor.clipboard = object : CodeClipboard { override var text: String? = null }
        editor.selectOne(editor.buffer.placeOf(from), editor.buffer.placeOf(to))
        CodeScene(editor, theme, 900, 400, content = { focus -> MarkdownLive(editor, theme, Modifier, focusRequester = focus) }).use { scene ->
            scene.frames(3)
            Live(editor, scene).use()
        }
    }

    private val head = "| Aa  | Bb  |\n| --- | --- |\n"

    @Test
    fun deletingAWordOrACharacterStopsAtTheCellsEnds() {
        for (modifiers in listOf(0, CTRL_DOWN_MASK)) {
            live("$head| one | ^two |\n") { key(VK_BACK_SPACE, modifiers); reads("$head| one | ^two |\n") }
            live("$head| one^ | two |\n") { key(VK_DELETE, modifiers); reads("$head| one^ | two |\n") }
        }
        live("$head| one | two^ |\n") { key(VK_BACK_SPACE, CTRL_DOWN_MASK); reads("$head| one | ^ |\n") }
    }

    @Test
    fun deletingOverCellsEmptiesThemAndKeepsTheRows() {
        live("$head| o^ne | tw^o |\n") {
            key(VK_BACK_SPACE)
            reads("$head| o^ | o |\n")
            key(VK_Z, CTRL_DOWN_MASK)
            reads("$head| o^ne | tw^o |\n")
            key(VK_X, CTRL_DOWN_MASK)
            reads("$head| o^ | o |\n")
        }
        live("$head| o^ne | two |\n| three | fo^ur |\n") { key(VK_DELETE); reads("$head| o^ |  |\n|  | ur |\n") }
        live("| A^a  | Bb  |\n| --- | --- |\n| o^ne | two |\n") { key(VK_DELETE); reads("| A^ |  |\n| --- | --- |\n| ne | two |\n") }
        live("$head| o^ne | tw^o |\n") { type("x"); reads("$head| ox^ | o |\n") }
    }

    @Test
    fun aPipeOrALineBreakPutInACellIsItsText() {
        live("$head| one^ | two |\n") {
            type("|")
            reads("$head| one\\|^ | two |\n")
            type("z")
            key(VK_BACK_SPACE)
            // The pipe and its backslash go together.
            key(VK_BACK_SPACE)
            reads("$head| one^ | two |\n")
            paste("a|b\nc\n")
            reads("$head| onea\\|b<br>c^ | two |\n")
        }
        // A backslash next to the closing pipe does not escape it.
        live("|A|B|\n|-|-|\n|x^|y|\n") { type("\\"); reads("|A|B|\n|-|-|\n|x\\^ |y|\n"); type("|"); reads("|A|B|\n|-|-|\n|x\\|^ |y|\n") }
    }

    @Test
    fun whatFollowsAPipeInACellIsDrawnOnceAndEditedWhereItStands() {
        fun Live.drawn() = (editor.rows as LiveState).ownerOf(editor.buffer.offsetOf(editor.primary.caret))!!.length
        live("$head| one^ | two |\n") {
            type("|")
            assertEquals("one|".length, drawn())
            type("z")
            assertEquals("one|z".length, drawn())
            type("y")
            reads("$head| one\\|zy^ | two |\n")
            assertEquals("one|zy".length, drawn())
        }
        for (cell in listOf("x\\|y", "x\\|y\\|z", "a\\|**b** c", "`a\\|b` c", "\\|")) {
            // A column wide enough that no cell wraps, as End goes to the end of the row.
            val wide = "| A wide enough column | Bb  |\n| --- | --- |\n"
            live("$wide| ^$cell | two |\n") { key(VK_END); type("q"); reads("$wide| ${cell}q^ | two |\n") }
        }
        live("$head| x\\|y^z | two |\n") { key(VK_LEFT); type("q"); reads("$head| x\\|q^yz | two |\n") }
    }

    @Test
    fun cellsWithNothingBetweenTheirPipesAreEdited() {
        live("|A|B|\n|-|-|\n|x^||\n|||\n\nend\n") {
            key(VK_RIGHT)
            reads("|A|B|\n|-|-|\n|x|^|\n|||\n\nend\n")
            key(VK_BACK_SPACE)
            key(VK_DELETE)
            reads("|A|B|\n|-|-|\n|x|^|\n|||\n\nend\n")
            key(VK_RIGHT)
            reads("|A|B|\n|-|-|\n|x||\n|^||\n\nend\n")
            key(VK_LEFT)
            type("y")
            reads("|A|B|\n|-|-|\n|x|y^|\n|||\n\nend\n")
        }
    }

    @Test
    fun tabGivesAShortRowItsCell() {
        live("$head| on^e |\n") { key(VK_TAB); type("x"); reads("$head| one | x^    |\n") }
    }

    @Test
    fun tabAndEnterWorkInQuotesAndLists() {
        for ((first, rest) in listOf("> " to "> ", "- " to "  ", "> - " to ">   ")) {
            fun table(vararg rows: String) = "$first| Aa  | Bb  |\n$rest| --- | --- |\n" + rows.joinToString("") { "$rest$it\n" }
            live(table("| on^e | two |")) {
                key(VK_TAB)
                reads(table("| one | ^two^ |"))
                key(VK_TAB)
                reads(table("| one | two |", "| ^    |     |"))
                key(VK_ENTER)
                reads(table("| one | two |", "|     |     |", "| ^    |     |"))
            }
        }
    }

    @Test
    fun aTableWrittenInAFenceIsCode() {
        live("```\n$head| on^e | two |\n```\n") { type("|"); key(VK_ENTER); reads("```\n$head| on|\n^e | two |\n```\n") }
    }

    @Test
    fun trailingEscapedPipeWithoutClosingPipeStillFormsLastCell() {
        val row = "| one | two \\|"
        val spans = MarkdownTables.cells(row)
        assertEquals(2, spans.size)
        assertEquals("one", row.substring(spans[0]))
        assertEquals("two \\|", row.substring(spans[1]))
    }
}
