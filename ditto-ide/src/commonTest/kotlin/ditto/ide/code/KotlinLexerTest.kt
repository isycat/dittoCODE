package ditto.ide.code

import ditto.ide.installTestLanguages
import ditto.ide.code.languages.KotlinLanguage
import kotlin.test.Test
import kotlin.test.assertEquals

/** Kotlin read as IntelliJ IDEA's Kotlin plugin reads it for colour. */
class KotlinLexerTest {
    init {
        installTestLanguages()
    }

    private fun spans(text: String, line: Int = 0): List<Pair<String, String>> {
        val buffer = TextBuffer(text)
        val tokens = Highlighter(buffer, KotlinLanguage.lexer()).tokens(line)
        return (tokens.indices step 3).map { buffer.line(line).substring(tokens[it], tokens[it + 1]) to HighlightKey.byId(tokens[it + 2]).name }
    }

    @Test
    fun templatesInStringsAreTheirEscapesAndTheirCode() {
        assertEquals(
            listOf(
                "val" to "KOTLIN_KEYWORD_VAL", "=" to "KOTLIN_OPERATION_SIGN", "\"" to "KOTLIN_STRING", "\\n$" to "KOTLIN_STRING_ESCAPE",
                "\${" to "KOTLIN_STRING_ESCAPE", "." to "KOTLIN_DOT", "}" to "KOTLIN_STRING_ESCAPE", "\"" to "KOTLIN_STRING",
            ),
            spans("val inner = \"\\n\$indent\${language.indent}\""),
        )
    }

    @Test
    fun escapesAreStringEscapesInStringsAndUncolouredInCharacters() {
        assertEquals(listOf("\"a" to "KOTLIN_STRING", "\\t" to "KOTLIN_STRING_ESCAPE", "b\"" to "KOTLIN_STRING"), spans("\"a\\tb\""))
        assertEquals(listOf("'" to "KOTLIN_STRING", "'" to "KOTLIN_STRING"), spans("'\\n'"))
    }

    @Test
    fun rawStringsSpanLinesAndKDocTagsStandOut() {
        val text = "val s = \"\"\"one\ntwo \$x\nthree\"\"\" + 1\n/** Says [it].\n * @param x the x\n */"
        assertEquals(listOf("two " to "KOTLIN_STRING", "$" to "KOTLIN_STRING_ESCAPE"), spans(text, 1))
        assertEquals(listOf("three\"\"\"" to "KOTLIN_STRING", "+" to "KOTLIN_OPERATION_SIGN", "1" to "KOTLIN_NUMBER"), spans(text, 2))
        assertEquals(listOf(" * " to "KOTLIN_DOC_COMMENT", "@param" to "KOTLIN_DOC_COMMENT+KDOC_TAG_NAME", " x the x" to "KOTLIN_DOC_COMMENT"), spans(text, 4))
    }
}
