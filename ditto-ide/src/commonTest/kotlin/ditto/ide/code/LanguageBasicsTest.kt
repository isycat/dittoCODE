package ditto.ide.code

import ditto.ide.installTestLanguages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Every language the code editor knows has its basic interactions (IDE-32, docs/languages.md): Ctrl+/ commenting a line out
 * and back in, brackets and quotes closed as they are typed, and Enter indenting after an opener. Its text coloured and its
 * regions folding are LanguageColoursTest's and LanguageFoldsTest's, on the platforms that have them all.
 */
class LanguageBasicsTest {
    init {
        installTestLanguages()
    }

    @Test
    fun everyLanguageHasASample() {
        assertEquals(Language.all.filter { it !== Language.PLAIN }.toSet(), LanguageSamples.all.keys, "a sample for each language the editor knows")
    }

    @Test
    fun ctrlSlashCommentsTheLineOutAndBackIn() {
        for ((language, sample) in LanguageSamples.all) {
            val editor = CodeEditor(sample.text, language)
            editor.selectOne(Place(0, 2))
            val first = editor.buffer.line(0)
            CodeActions.toggleComment(editor)
            val marker = language.lineComment ?: language.blockComment?.first
            if (marker == null) {
                assertEquals(first, editor.buffer.line(0), "$language has no comments: the line stays")
                continue
            }
            val line = editor.buffer.line(0)
            assertTrue(line.trimStart().startsWith(marker), "$language comments the line out: $line")
            language.blockComment?.takeIf { language.lineComment == null }?.let { (open, close) ->
                assertEquals("$open $first $close", line, "$language wraps the line in a block comment")
            }
            CodeActions.toggleComment(editor)
            assertEquals(first, editor.buffer.line(0), "$language comments it back in")
        }
    }

    @Test
    fun anOpeningBracketOrQuoteTypedClosesAndEnterIndentsAfterIt() {
        for ((language, sample) in LanguageSamples.all) {
            val editor = CodeEditor("x\n", language)
            editor.selectOne(Place(0, 1))
            val pairs = language.brackets
            for (i in pairs.indices step 2) {
                editor.setText("x \n", EditKind.TYPING)
                editor.selectOne(Place(0, 2))
                CodeActions.type(editor, pairs[i].toString())
                assertEquals("x ${pairs[i]}${pairs[i + 1]}", editor.buffer.line(0), "$language closes ${pairs[i]}")
            }
            for (quote in language.quotes) {
                editor.setText("x \n", EditKind.TYPING)
                editor.selectOne(Place(0, 2))
                CodeActions.type(editor, quote.toString())
                assertEquals("x $quote$quote", editor.buffer.line(0), "$language closes $quote")
            }
            val opener = sample.opener ?: continue
            editor.setText("x = \n", EditKind.TYPING)
            editor.selectOne(Place(0, 4))
            CodeActions.type(editor, opener)
            CodeActions.newLine(editor)
            assertEquals(language.indent, editor.buffer.line(1).takeWhile { it == ' ' }, "$language indents after $opener")
        }
    }
}
