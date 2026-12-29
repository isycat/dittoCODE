package ditto.ide

import androidx.compose.ui.unit.IntOffset
import com.isycat.compose.ditto.MenuItem
import kotlinx.coroutines.runBlocking
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.SpellMarks
import ditto.ide.markdown.MarkdownLanguage
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import toolkit.ui.spell.SpellChecker
import toolkit.ui.spell.SpellChecking
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class SpellMenuTest {
    private val added = ArrayList<String>()

    init {
        SpellChecking.use(object : SpellChecker {
            override val name = "word list"
            override fun misspelled(word: String) = word in setOf("teh", "wrnog")
            override fun suggestions(word: String, limit: Int) = if (word == "teh") listOf("the", "tech", "ten") else emptyList()
            override fun addToDictionary(word: String) {
                added += word
            }
        })
    }

    @AfterEach
    fun cleanUp() = SpellChecking.use(null)

    /** The row named [text] of the menu open. */
    private fun EditorMenuState.item(text: String) = items(open!!).filterIsInstance<MenuItem>().first { it.text == text }

    private fun opened(text: String): Triple<CodeEditor, SpellMarks, EditorMenuState> {
        val editor = CodeEditor(text, MarkdownLanguage)
        val marks = SpellMarks(editor)
        runBlocking { marks.read(SpellChecking.active!!, editor.revision) }
        return Triple(editor, marks, EditorMenuState(editor, marks, { CodeCommands(goToDefinition = {}, rename = {}) }) { id -> if (id == "cut") "Ctrl+X" else null })
    }

    @Test
    fun aRightClickOnAMisspelledWordOpensItsSuggestionsAndAddAndIgnoreAndOnAnythingElseOpensNothing() {
        val (_, _, menu) = opened("a teh cat wrnog\n")
        menu.request(Place(0, 4), IntOffset(10, 20))
        assertNotNull(menu.open)
        runBlocking { menu.suggest() }
        assertEquals(listOf("the", "tech", "ten", "Add to dictionary", "Ignore"), menu.items(menu.open!!).map { (it as? MenuItem)?.text }.take(5))
        menu.close()
        menu.request(Place(0, 7), IntOffset(0, 0))
        assertNotNull(menu.open, "the menu opens on anything")
        assertNull(menu.open!!.word, "cat is spelled rightly: no spelling rows")
        assertEquals(listOf("Cut", "Copy", "Paste", "Select all", null, "Go to definition", "Rename\u2026", null, "String manipulation"), menu.items(menu.open!!).map { (it as? MenuItem)?.text })
        assertEquals("Ctrl+X", menu.item("Cut").keys, "the keys come from the keymap")
        menu.request(Place(0, 12), IntOffset(0, 0))
        runBlocking { menu.suggest() }
        assertEquals("No suggestions", (menu.items(menu.open!!).first() as MenuItem).text)
    }

    @Test
    fun aRightClickOutsideTheSelectionMovesTheCaretThereAndOnItKeepsTheSelection() {
        val (editor, _, menu) = opened("a teh cat wrnog\n")
        editor.selectOne(Place(0, 0), Place(0, 1))
        menu.request(Place(0, 8), IntOffset(0, 0))
        assertEquals(Place(0, 8), editor.primary.caret)
        assertEquals(true, editor.primary.empty)
        editor.selectOne(Place(0, 6), Place(0, 9))
        menu.request(Place(0, 7), IntOffset(0, 0))
        assertEquals(Place(0, 6), editor.primary.start, "inside the selection it stays")
    }

    @Test
    fun theEditRowsActOnTheEditorAndTheCodeRowsOnlyWhereTheLanguageHasThem() {
        val (editor, _, menu) = opened("a teh cat wrnog\n")
        editor.selectOne(Place(0, 2), Place(0, 5))
        menu.request(Place(0, 3), IntOffset(0, 0))
        menu.item("Select all").onClick()
        assertEquals(Place(0, 0), editor.primary.start)
        editor.selectOne(Place(0, 2), Place(0, 5))
        menu.request(Place(0, 3), IntOffset(0, 0))
        menu.item("Cut").onClick()
        assertEquals("a  cat wrnog\n", editor.text)
        // The code rows run the commands the views gave, the definition at the place clicked.
        val definitions = ArrayList<Place>()
        var renamed = 0
        val coded = EditorMenuState(editor, SpellMarks(editor), { CodeCommands(goToDefinition = { definitions += it }, rename = { renamed++ }) })
        coded.request(Place(0, 4), IntOffset(0, 0))
        coded.item("Go to definition").onClick()
        coded.item("Rename\u2026").onClick()
        assertEquals(listOf(Place(0, 4)), definitions)
        assertEquals(1, renamed)
        val plain = EditorMenuState(editor, SpellMarks(editor))
        plain.request(Place(0, 0), IntOffset(0, 0))
        assertEquals(listOf("Cut", "Copy", "Paste", "Select all", null, "String manipulation"), plain.items(plain.open!!).map { (it as? MenuItem)?.text }, "no definition or rename where there are none")
    }

    @Test
    fun choosingASuggestionReplacesTheWordAsOneUndoStepAndAddAndIgnoreClearTheMark() {
        val (editor, marks, menu) = opened("a teh cat wrnog\n")
        menu.request(Place(0, 3), IntOffset(0, 0))
        runBlocking { menu.suggest() }
        menu.item("the").onClick()
        assertEquals("a the cat wrnog\n", editor.text)
        assertEquals(Place(0, 5), editor.primary.caret)
        editor.undo.undo()
        assertEquals("a teh cat wrnog\n", editor.text, "one undo takes it back")

        runBlocking { marks.read(SpellChecking.active!!, editor.revision) }
        menu.close()
        menu.request(Place(0, 3), IntOffset(0, 0))
        menu.item("Add to dictionary").onClick()
        assertEquals(listOf("teh"), added)
        runBlocking { marks.read(SpellChecking.active!!, editor.revision) }
        assertEquals(listOf("wrnog"), marks.words.map { it.text })
        menu.request(Place(0, 11), IntOffset(0, 0))
        menu.item("Ignore").onClick()
        runBlocking { marks.read(SpellChecking.active!!, editor.revision) }
        assertEquals(emptyList(), marks.words)
    }

    @Test
    fun aRepeatedWordOffersDeletingItWithTheSpaceBeforeIt() {
        val (editor, marks, menu) = opened("a cat\nsat on the  The mat\n")
        assertEquals(listOf("The"), marks.words.map { it.text })
        menu.request(Place(1, 13), IntOffset(0, 0))
        runBlocking { menu.suggest() }
        assertEquals(listOf("Delete repeated word", null, "Cut"), menu.items(menu.open!!).map { (it as? MenuItem)?.text }.take(3))
        (menu.items(menu.open!!).first() as MenuItem).onClick()
        assertEquals("a cat\nsat on the mat\n", editor.text)
        assertEquals(Place(1, 10), editor.primary.caret)
        editor.undo.undo()
        assertEquals("a cat\nsat on the  The mat\n", editor.text, "one undo takes it back")
    }
}
