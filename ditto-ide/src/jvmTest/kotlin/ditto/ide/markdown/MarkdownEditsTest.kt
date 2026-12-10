package ditto.ide.markdown

import ditto.ide.code.CodeActions
import ditto.ide.code.CodeClipboard
import ditto.ide.code.CodeEditor
import ditto.ide.code.Place
import ditto.ide.code.languages.MarkdownLanguage
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** The formatting keys of a Markdown tab, and the marks typed over a selection, as Markdown All in One and Typora do them. */
class MarkdownEditsTest {
    private fun editor(text: String, from: Int, to: Int = from, clipboard: String? = null) = CodeEditor(text, MarkdownLanguage).also {
        it.clipboard = object : CodeClipboard { override var text: String? = clipboard }
        it.selectOne(it.buffer.placeOf(from), it.buffer.placeOf(to))
    }

    private fun CodeEditor.selection() = selected(primary)

    @Test
    fun boldWrapsTheSelectionAndTakesItOffAgain() {
        val editor = editor("one two three", 4, 7)
        assertFalse(!MarkdownEdits.perform(editor, MarkdownAction.BOLD))
        assertEquals("one **two** three", editor.text)
        assertEquals("two", editor.selection(), "what was selected stays selected")
        MarkdownEdits.perform(editor, MarkdownAction.BOLD)
        assertEquals("one two three", editor.text)
        assertEquals("two", editor.selection())
        // Selected with its marks, they come off as well.
        val marked = editor("one **two** three", 4, 11)
        MarkdownEdits.perform(marked, MarkdownAction.BOLD)
        assertEquals("one two three", marked.text)
    }

    @Test
    fun withNothingSelectedTheWordAtTheCaretIsFormattedOrAPairIsOpened() {
        val word = editor("one two three", 5)
        MarkdownEdits.perform(word, MarkdownAction.ITALIC)
        assertEquals("one *two* three", word.text)
        val none = editor("one  two", 4)
        MarkdownEdits.perform(none, MarkdownAction.CODE)
        assertEquals("one `` two", none.text)
        assertEquals(Place(0, 5), none.primary.caret, "the caret between the marks")
        val struck = editor("a b", 2)
        MarkdownEdits.perform(struck, MarkdownAction.STRIKETHROUGH)
        assertEquals("a ~~b~~", struck.text)
    }

    @Test
    fun underlineWrapsInTheUTagAndTakesItOffAgain() {
        val under = editor("one two three", 4, 7)
        MarkdownEdits.perform(under, MarkdownAction.UNDERLINE)
        assertEquals("one <u>two</u> three", under.text)
        assertEquals("two", under.selection())
        MarkdownEdits.perform(under, MarkdownAction.UNDERLINE)
        assertEquals("one two three", under.text)
    }

    @Test
    fun theHeadingLevelAndTheListKindOfTheSelectedLinesAreSaidForTheBarsMenus() {
        assertEquals(0, MarkdownEdits.headingLevel(editor("plain", 0, 5)))
        assertEquals(2, MarkdownEdits.headingLevel(editor("## two", 3, 6)))
        assertEquals(null, MarkdownEdits.headingLevel(editor("# one\ntext", 0, 9)), "lines of two levels have none")
        assertEquals(MarkdownAction.BULLETS, MarkdownEdits.listKind(editor("- a\n- b", 0, 7)))
        assertEquals(MarkdownAction.NUMBERS, MarkdownEdits.listKind(editor("1. a", 0, 4)))
        assertEquals(MarkdownAction.TASK, MarkdownEdits.listKind(editor("- [ ] a", 0, 7)))
        assertEquals(null, MarkdownEdits.listKind(editor("- a\ntext", 0, 8)))
    }

    @Test
    fun anInsertionGoesAfterWhatIsSelectedWhichStaysWhole() {
        val inserted = editor("one two", 0, 3)
        MarkdownEdits.insert(inserted, "\uD83D\uDE00")
        assertEquals("one\uD83D\uDE00 two", inserted.text)
    }

    @Test
    fun aLinkTakesItsAddressFromTheClipboardOrLeavesItToType() {
        val typed = editor("see docs now", 4, 8)
        MarkdownEdits.perform(typed, MarkdownAction.LINK)
        assertEquals("see [docs](url) now", typed.text)
        assertEquals("url", typed.selection(), "the address is selected to type over")
        val pasted = editor("see docs now", 4, 8, clipboard = "https://example.com/a")
        MarkdownEdits.perform(pasted, MarkdownAction.LINK)
        assertEquals("see [docs](https://example.com/a) now", pasted.text)
        val address = editor("go https://example.com now", 3, 22)
        MarkdownEdits.perform(address, MarkdownAction.LINK)
        assertEquals("go [](https://example.com) now", address.text)
        assertEquals(Place(0, 4), address.primary.caret, "an address selected leaves the words to type")
    }

    @Test
    fun headingsTurnOnAndOffAndChangeLevel() {
        val editor = editor("Title\n\nBody", 2)
        MarkdownEdits.perform(editor, MarkdownAction.HEADING_2)
        assertEquals("## Title\n\nBody", editor.text)
        assertEquals(Place(0, 5), editor.primary.caret, "the caret keeps its place in the words")
        MarkdownEdits.perform(editor, MarkdownAction.HEADING_3)
        assertEquals("### Title\n\nBody", editor.text)
        MarkdownEdits.perform(editor, MarkdownAction.HEADING_3)
        assertEquals("Title\n\nBody", editor.text, "again turns it off")
        MarkdownEdits.perform(editor, MarkdownAction.HEADING_1)
        MarkdownEdits.perform(editor, MarkdownAction.PARAGRAPH)
        assertEquals("Title\n\nBody", editor.text)
        // Every line a selection touches.
        val many = editor("a\nb\nc", 0, 3)
        MarkdownEdits.perform(many, MarkdownAction.HEADING_1)
        assertEquals("# a\n# b\nc", many.text)
        many.undo.undo()
        assertEquals("a\nb\nc", many.text, "one undo step")
    }

    @Test
    fun theTaskBoxTicksUntickedAndMakesATaskOfAPlainLineOrAnItem() {
        val editor = editor("- [ ] one\n- two\nthree\n1. four", 0, 32)
        MarkdownEdits.perform(editor, MarkdownAction.TASK)
        assertEquals("- [x] one\n- [ ] two\n- [ ] three\n1. [ ] four", editor.text)
        MarkdownEdits.perform(editor, MarkdownAction.TASK)
        assertEquals("- [ ] one\n- [x] two\n- [x] three\n1. [x] four", editor.text)
    }

    @Test
    fun aMarkTypedOverASelectionWrapsIt() {
        val editor = editor("one two three", 4, 7)
        CodeActions.type(editor, "*")
        assertEquals("one *two* three", editor.text)
        assertEquals("two", editor.selection(), "kept selected")
        CodeActions.type(editor, "*")
        assertEquals("one **two** three", editor.text, "a second one makes it bold")
        for (mark in listOf("_", "~", "`", "[", "(")) {
            val each = editor("a word b", 2, 6)
            CodeActions.type(each, mark)
            val closing = when (mark) { "[" -> "]"; "(" -> ")"; else -> mark }
            assertEquals("a ${mark}word$closing b", each.text, mark)
        }
        // Nothing selected, a star is just a star.
        val plain = editor("a  b", 2)
        CodeActions.type(plain, "*")
        assertEquals("a * b", plain.text)
    }

    @Test
    fun quotesAndListsTurnOnAndOffOverEveryLineSelected() {
        val editor = editor("one\ntwo\n\nfour", 0, 14)
        MarkdownEdits.perform(editor, MarkdownAction.QUOTE)
        assertEquals("> one\n> two\n\n> four", editor.text, "a blank line is left alone")
        MarkdownEdits.perform(editor, MarkdownAction.QUOTE)
        assertEquals("one\ntwo\n\nfour", editor.text)
        MarkdownEdits.perform(editor, MarkdownAction.BULLETS)
        assertEquals("- one\n- two\n\n- four", editor.text)
        // A numbered list over a bulleted one swaps the marks; again, it comes off.
        MarkdownEdits.perform(editor, MarkdownAction.NUMBERS)
        assertEquals("1. one\n2. two\n\n3. four", editor.text)
        MarkdownEdits.perform(editor, MarkdownAction.NUMBERS)
        assertEquals("one\ntwo\n\nfour", editor.text)
        val indented = editor("  a\n  b", 0, 7)
        MarkdownEdits.perform(indented, MarkdownAction.BULLETS)
        assertEquals("  - a\n  - b", indented.text, "indent kept")
    }
}
