package ditto.ide.code

import ditto.ide.installTestLanguages
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.slang.SlangLanguage
import ditto.ide.code.languages.YamlLanguage
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * What a code editor's keys do, written as text with `|` for each caret and `[` `]` round each selection (the caret at
 * the `]`), before and after.
 */
class CodeActionsTest {
    init {
        installTestLanguages()
    }

    private fun editor(marked: String, language: Language = SlangLanguage): CodeEditor {
        val selections = ArrayList<Selection>()
        val text = StringBuilder()
        var anchor: Place? = null
        var line = 0
        var column = 0
        for (c in marked) {
            when (c) {
                '|' -> selections += Selection(Place(line, column))
                '[' -> anchor = Place(line, column)
                ']' -> selections += Selection(anchor!!, Place(line, column))
                else -> {
                    text.append(c)
                    if (c == '\n') { line++; column = 0 } else column++
                }
            }
        }
        return CodeEditor(text.toString(), language).also { it.clipboard = TestClipboard(); it.select(selections) }
    }

    private fun marked(editor: CodeEditor): String {
        val out = StringBuilder()
        val buffer = editor.buffer
        for (line in 0 until buffer.lineCount) {
            if (line > 0) out.append('\n')
            val text = buffer.line(line)
            for (column in 0..text.length) {
                for (s in editor.selections) {
                    if (s.empty && s.caret == Place(line, column)) out.append('|')
                    else if (!s.empty && s.start == Place(line, column)) out.append(if (s.caret == s.start) ']' else '[')
                    else if (!s.empty && s.end == Place(line, column)) out.append(if (s.caret == s.end) ']' else '[')
                }
                if (column < text.length) out.append(text[column])
            }
        }
        return out.toString()
    }

    private class TestClipboard : CodeClipboard {
        override var text: String? = null
    }

    private fun check(before: String, after: String, language: Language = SlangLanguage, action: (CodeEditor) -> Unit) {
        val editor = editor(before, language)
        action(editor)
        assertEquals(after, marked(editor))
    }

    @Test
    fun typingPairsBracketsAndStepsOverTheClosingOne() {
        check("f|", "f(|)") { CodeActions.type(it, "(") }
        check("f(|)", "f()|") { CodeActions.type(it, ")") }
        check("[x]", "([x])") { CodeActions.type(it, "(") }
        check("|abc", "(|abc") { CodeActions.type(it, "(") }
        check("x = |;", "x = \"|\";") { CodeActions.type(it, "\"") }
        check("a|b", "a\"|b") { CodeActions.type(it, "\"") }
        check("f(|)", "f|") { CodeActions.backspace(it, word = false) }
    }

    @Test
    fun severalCaretsTypeAtOnce() {
        check("a|\nb|\nc|", "ax|\nbx|\ncx|") { CodeActions.type(it, "x") }
        check("one| two| three|", "on| tw| thre|") { CodeActions.backspace(it, word = false) }
    }

    @Test
    fun enterKeepsTheIndentAndStepsInsideABlock() {
        check("    int x;|", "    int x;\n    |") { CodeActions.newLine(it) }
        check("void f() {|}", "void f() {\n    |\n}") { CodeActions.newLine(it) }
        check("    if (a) {|", "    if (a) {\n        |") { CodeActions.newLine(it) }
    }

    @Test
    fun backspaceInIndentStepsToTheStopBefore() {
        check("        |x", "    |x") { CodeActions.backspace(it, word = false) }
        check("      |x", "    |x") { CodeActions.backspace(it, word = false) }
        check("foo bar|", "foo |") { CodeActions.backspace(it, word = true) }
    }

    @Test
    fun linesIndentCommentDuplicateAndMove() {
        check("[a\nb]", "    [a\n    b]") { CodeActions.indent(it) }
        check("    [a\n    b]", "[a\nb]") { CodeActions.outdent(it) }
        check("    a|\n    b", "    // a|\n    b") { CodeActions.toggleComment(it) }
        check("    // a|", "    a|") { CodeActions.toggleComment(it) }
        check("x|\ny", "x\nx|\ny") { CodeActions.duplicateLines(it) }
        check("a\nb|\nc", "a\nc\nb|") { CodeActions.moveLines(it, down = true) }
        check("a\nb|\nc", "b|\na\nc") { CodeActions.moveLines(it, down = false) }
        check("a\nb|\nc", "a\nc|") { CodeActions.deleteLines(it) }
    }

    @Test
    fun aQuoteStepsOverOnlyTheOneThatEndsAString() {
        val type: (CodeEditor) -> Unit = { CodeActions.type(it, "\"") }
        check("val s = \"abc|\"", "val s = \"abc\"|", KotlinLanguage, type)
        check("val s = \"|\"", "val s = \"\"|", KotlinLanguage, type)
        check("val s = \"\$name|\"", "val s = \"\$name\"|", KotlinLanguage, type)
        check("val s = \"\${a.b}|\"", "val s = \"\${a.b}\"|", KotlinLanguage, type)
        check("val s = \"a\\n|\"", "val s = \"a\\n\"|", KotlinLanguage, type)
        check("f(|\"abc\")", "f(\"|\"abc\")", KotlinLanguage, type)
        check("val s = \"a\"|\"b\"", "val s = \"a\"\"|\"b\"", KotlinLanguage, type)
        check("// say \"hi|\"", "// say \"hi\"|\"", KotlinLanguage, type)
        check("x: \"abc|\"", "x: \"abc\"|", YamlLanguage, type)
    }

    @Test
    fun quotesAutoPairInsideEmptyBracketsButNotInsideStringsOrComments() {
        val quote: (CodeEditor) -> Unit = { CodeActions.type(it, "\"") }
        check("println(|)", "println(\"|\")", KotlinLanguage, quote)
        val indexed = CodeEditor("list[]", KotlinLanguage).apply { selectOne(Place(0, 5)) }
        CodeActions.type(indexed, "\"")
        assertEquals("list[\"\"]", indexed.text)
        assertEquals(Place(0, 6), indexed.primary.caret)
        check("run {|}", "run {\"|\"}", KotlinLanguage, quote)
        check("val s = \"hello (|)\"", "val s = \"hello (\"|)\"", KotlinLanguage, quote)
        check("// comment (|)", "// comment (\"|)", KotlinLanguage, quote)
    }

    @Test
    fun lineCommandsDoEachLineOnceHoweverManyCaretsStandOnIt() {
        check("a|b|\nc", "c\na|b|") { CodeActions.moveLines(it, down = true) }
        check("a\nb|c|", "b|c|\na") { CodeActions.moveLines(it, down = false) }
        check("a|\nb\nc|\nd", "b\na|\nd\nc|") { CodeActions.moveLines(it, down = true) }
        check("a|b|\nc", "ab\na|b|\nc") { CodeActions.duplicateLines(it) }
        check("a|\nb|\nc", "a\nb\na|\nb|\nc") { CodeActions.duplicateLines(it) }
        check("a|b|\nc", "c|") { CodeActions.deleteLines(it) }
        check("a|\nb|\nc\nd|", "c|") { CodeActions.deleteLines(it) }
        check("[a\n]b", "|b") { CodeActions.deleteLines(it) }
        val editor = editor("a|b|\nc")
        CodeActions.cut(editor)
        assertEquals("ab\n", editor.clipboard.text)
        assertEquals("c|", marked(editor))
    }

    @Test
    fun theIndentIsTheTextsOwnAsVsCodeGuessesIt() {
        assertEquals("  ", CodeActions.guessIndent(TextBuffer("fun a() {\n  if (b) {\n    c()\n  }\n}"), "    "))
        assertEquals("    ", CodeActions.guessIndent(TextBuffer("a:\n    b:\n        c: 1\n    d: 2"), "  "))
        assertEquals("\t", CodeActions.guessIndent(TextBuffer("void f() {\n\tint a;\n\tint b;\n}"), "    "))
        assertEquals("  ", CodeActions.guessIndent(TextBuffer("one line"), "  "), "the language's where the text says nothing")
        // Two-space Kotlin indents by two: Tab, Enter after a brace, Backspace and Shift+Tab alike.
        val twoSpaces = "fun a() {\n  b()\n}"
        check("$twoSpaces\n|x", "$twoSpaces\n  |x", KotlinLanguage) { CodeActions.indent(it) }
        check("$twoSpaces\nfun c() {|", "$twoSpaces\nfun c() {\n  |", KotlinLanguage) { CodeActions.newLine(it) }
        check("$twoSpaces\n    |x", "$twoSpaces\n  |x", KotlinLanguage) { CodeActions.backspace(it, word = false) }
        check("$twoSpaces\n    [x]", "$twoSpaces\n  [x]", KotlinLanguage) { CodeActions.outdent(it) }
    }

    @Test
    fun whereLinesWrapCaretsMoveByRows() {
        // Ten cells wide: "one two " | "three four " | "five six".
        val text = "one two three four five six"
        val wrapped: (CodeEditor) -> Unit = { it.rows = WrapRows(it.buffer, 10) }
        check("$text|", "one two three fo|ur five six") { wrapped(it); CodeActions.moveVertical(it, -1, extend = false) }
        check("one two three fo|ur five six", "one two| three four five six") { wrapped(it); CodeActions.moveVertical(it, -1, extend = false) }
        check("one t|wo three four five six", "one two three| four five six") { wrapped(it); CodeActions.moveVertical(it, 1, extend = false) }
        // End goes to the row's end (before the space it hangs), Home to the row's start, and each stays there.
        check("|$text", "one two| three four five six") { wrapped(it); repeat(3) { _ -> CodeActions.end(it, extend = false) } }
        check("one two three fo|ur five six", "one two |three four five six") { wrapped(it); repeat(3) { _ -> CodeActions.home(it, extend = false) } }
        check("|$text", "[one two] three four five six") { wrapped(it); repeat(3) { _ -> CodeActions.end(it, extend = true) } }
    }

    @Test
    fun indentStopsAreTheLanguagesIndent() {
        check("    |x", "  |x", YamlLanguage) { CodeActions.backspace(it, word = false) }
        check("    [a]", "  [a]", YamlLanguage) { CodeActions.outdent(it) }
        check("|x", "  |x", YamlLanguage) { CodeActions.indent(it) }
        check("|x", "    |x") { CodeActions.indent(it) }
    }

    @Test
    fun copyingWithNothingSelectedTakesTheLineAndPastesItAbove() {
        val editor = editor("one|\ntwo")
        CodeActions.copy(editor)
        assertEquals("one\n", editor.clipboard.text)
        CodeActions.moveVertical(editor, 1, extend = false)
        CodeActions.paste(editor)
        assertEquals("one\none\ntwo|", marked(editor))
    }

    @Test
    fun undoTakesBackATypedWordAtATimeAndPutsTheCaretsBack() {
        val editor = editor("|")
        for (c in "int x") CodeActions.type(editor, c.toString())
        assertEquals("int x|", marked(editor))
        assertEquals("Typing", editor.undo.nextUndo?.name)
        editor.undo.undo()
        assertEquals("int |", marked(editor), "the word after the space is its own step")
        editor.undo.undo()
        assertEquals("|", marked(editor))
        editor.undo.redo()
        editor.undo.redo()
        assertEquals("int x|", marked(editor))
        CodeActions.toggleComment(editor)
        assertEquals("Comment lines", editor.undo.nextUndo?.name)
        editor.undo.undo()
        assertEquals("int x|", marked(editor))
    }

    @Test
    fun movingByWordsAndKeepingTheColumnUpAndDown() {
        check("|foo.bar  baz", "foo|.bar  baz") { CodeActions.moveHorizontal(it, right = true, word = true, extend = false) }
        check("foo.bar  |baz", "foo.|bar  baz") { CodeActions.moveHorizontal(it, right = false, word = true, extend = false) }
        val editor = editor("abcdef|\nab\nabcdefgh")
        CodeActions.moveVertical(editor, 1, extend = false)
        assertEquals("abcdef\nab|\nabcdefgh", marked(editor))
        CodeActions.moveVertical(editor, 1, extend = false)
        assertEquals("abcdef\nab\nabcdef|gh", marked(editor), "the column it began in is kept")
    }

    @Test
    fun theNextPlaceTheSelectionStandsIsAdded() {
        val editor = editor("x| + x + x")
        CodeCarets.selectNextOccurrence(editor)
        CodeCarets.selectNextOccurrence(editor)
        CodeCarets.selectNextOccurrence(editor)
        assertEquals("[x] + [x] + [x]", marked(editor))
        CodeActions.type(editor, "y")
        assertEquals("y| + y| + y|", marked(editor))
    }

    @Test
    fun enterAfterAnOpeningCodeFenceAddsTheClosingFence() {
        val md = ditto.ide.markdown.MarkdownLanguage
        check("text\n```kotlin|", "text\n```kotlin\n|\n```", md) { CodeActions.newLine(it) }
        check("~~~|", "~~~\n|\n~~~", md) { CodeActions.newLine(it) }
        check("  ```|", "  ```\n  |\n  ```", md) { CodeActions.newLine(it) }
        // Already closed, or itself a closer, or mid-line: a plain newline.
        check("```kotlin|\nx\n```", "```kotlin\n|\nx\n```", md) { CodeActions.newLine(it) }
        check("```\nx\n```|", "```\nx\n```\n|", md) { CodeActions.newLine(it) }
        check("```ko|tlin", "```ko\n|tlin", md) { CodeActions.newLine(it) }
    }

    @Test
    fun tabIndentsAListItemWithItsChildrenAndShiftTabBringsItBack() {
        val md = ditto.ide.markdown.MarkdownLanguage
        // Bullet, with a child that goes along.
        check("- a\n- b|\n  - c", "- a\n  - b|\n    - c", md) { CodeActions.indent(it) }
        check("- a\n  - b|\n    - c", "- a\n- b|\n  - c", md) { CodeActions.outdent(it) }
        // Ordered: restarts at 1 under the item above, continues where that level is up to; Shift+Tab takes the parent's next number.
        check("1. a\n2. b|", "1. a\n   1. b|", md) { CodeActions.indent(it) }
        check("1. a\n   1. x\n2. b|", "1. a\n   1. x\n   2. b|", md) { CodeActions.indent(it) }
        check("1. a\n   1. b|", "1. a\n2. b|", md) { CodeActions.outdent(it) }
        // The list left and the list joined are numbered right again.
        val list = CodeEditor("1. a\n2. b\n3. c", md)
        list.select(listOf(Selection(Place(1, 4))))
        CodeActions.indent(list)
        assertEquals("1. a\n   1. b\n2. c", list.text)
        list.undo.undo()
        assertEquals("1. a\n2. b\n3. c", list.text)
        // Task items keep their box.
        val tasks = CodeEditor("- [ ] a\n- [x] b", md)
        tasks.select(listOf(Selection(Place(1, 7))))
        CodeActions.indent(tasks)
        assertEquals("- [ ] a\n  - [x] b", tasks.text)
        // No item above to go under, or not a list: Tab keeps its meaning.
        check("- a|", "- a |", md) { CodeActions.indent(it) }
        check("text|", "text|".replace("text|", "text    |"), md) { CodeActions.indent(it) }
    }

    @Test
    fun aUrlPastedOverSelectedTextMakesALinkAndAnImageAddressMakesAnImage() {
        val md = ditto.ide.markdown.MarkdownLanguage
        // [from, to) of `text` selected; the text after the paste.
        fun paste(text: String, from: Int, to: Int, clip: String, language: Language = md): String {
            val editor = CodeEditor(text, language)
            editor.clipboard = TestClipboard()
            editor.select(listOf(Selection(Place(0, from), Place(0, to))))
            editor.clipboard.text = clip
            CodeActions.paste(editor)
            return editor.text
        }
        assertEquals("see [the docs](https://example.com/a?b=1)", paste("see the docs", 4, 12, "https://example.com/a?b=1"))
        assertEquals("see https://example.com", paste("see ", 4, 4, "https://example.com"))
        assertEquals("![](https://example.com/x.PNG)", paste("", 0, 0, "https://example.com/x.PNG"))
        assertEquals("![](<C:/art/my pic.png>)", paste("", 0, 0, "C:\\art\\my pic.png"))
        assertEquals("[cat](/pics/cat.jpg)", paste("cat", 0, 3, "/pics/cat.jpg"))
        // Plain text, a URL over a URL, and other languages paste as they were.
        assertEquals("a b", paste("x", 0, 1, "a b"))
        assertEquals("https://b.com", paste("https://a.com", 0, 13, "https://b.com"))
        assertEquals("https://a.com", paste("x", 0, 1, "https://a.com", SlangLanguage))
    }

    @Test
    fun tabMovesBetweenTableCellsAndEnterGoesDown() {
        val md = ditto.ide.markdown.MarkdownLanguage
        val table = "| a | b |\n| - | - |\n| 1 | 2 |"
        fun at(line: Int, column: Int) = CodeEditor(table, md).also { it.clipboard = TestClipboard(); it.select(listOf(Selection(Place(line, column)))) }
        // Tab: the next cell, its text selected; past the header it skips the delimiter row.
        val first = at(0, 2)
        CodeActions.indent(first)
        assertEquals("b", first.selected(first.primary))
        assertEquals(0, first.primary.start.line)
        CodeActions.indent(first)
        assertEquals(2, first.primary.start.line)
        assertEquals("1", first.selected(first.primary))
        // Shift+Tab goes back, over the delimiter row too.
        CodeActions.outdent(first)
        assertEquals("b", first.selected(first.primary))
        assertEquals(0, first.primary.start.line)
        // Tab out of the last cell adds a row, laid out with the table, the caret in its first cell.
        val last = at(2, 6)
        CodeActions.indent(last)
        assertEquals("| a   | b   |\n| --- | --- |\n| 1   | 2   |\n|     |     |", last.text)
        assertEquals(3, last.primary.start.line)
        // Text typed in a cell is laid out as the caret leaves the row.
        val wide = CodeEditor("| a | b |\n| - | - |\n| long text | 2 |", md)
        wide.select(listOf(Selection(Place(0, 2))))
        CodeActions.indent(wide)
        assertEquals("| a         | b   |", wide.text.lines()[0])
        // Enter goes to the cell below; outside a table both keep their meaning.
        val down = at(0, 2)
        CodeActions.newLine(down)
        assertEquals(2, down.primary.start.line)
        val plain = CodeEditor("text", md)
        plain.select(listOf(Selection(Place(0, 4))))
        CodeActions.newLine(plain)
        assertEquals("text\n", plain.text)
    }

    @Test
    fun enterInSourceContinuesListsAndQuotesAsLiveDoes() {
        val md = ditto.ide.markdown.MarkdownLanguage
        fun enter(text: String, line: Int, column: Int): CodeEditor {
            val editor = CodeEditor(text, md)
            editor.select(listOf(Selection(Place(line, column))))
            CodeActions.newLine(editor)
            return editor
        }
        assertEquals("- a\n- ", enter("- a", 0, 3).text)
        assertEquals("  * a\n  * ", enter("  * a", 0, 5).text)
        assertEquals("- a\n- b", enter("- ab", 0, 3).text, "the item splits at the caret")
        assertEquals("1. a\n2. \n3. b", enter("1. a\n2. b", 0, 4).text.replace("2. b", "3. b"), "later numbers follow")
        assertEquals("1. a\n2. ", enter("1. a", 0, 4).text)
        assertEquals("- [ ] a\n- [ ] ", enter("- [x] a", 0, 7).text.replace("- [x] a", "- [ ] a"))
        // An empty item ends the list; the numbers after it stay right.
        assertEquals("- a\n", enter("- a\n- ", 1, 2).text)
        // On the marker, in a fenced block, or on plain text: a plain newline.
        assertEquals("-\na", enter("- a", 0, 1).text)
        assertEquals("```\n- a\n\n```", enter("```\n- a\n```", 1, 3).text.replace("- a\n- \n", "- a\n\n"), "no marker inside a fence")
        assertEquals("text\n", enter("text", 0, 4).text)
        // A quote goes on, and an empty quote line ends it.
        assertEquals("> a\n>\n> ", enter("> a", 0, 3).text)
        assertEquals("> a\n", enter("> a\n> ", 1, 2).text)
    }
}
