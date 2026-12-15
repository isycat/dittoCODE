package ditto.ide.java

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class JavaModuleTest {
    private val text = """
        package demo;

        // region helpers
        public class Demo {
            public static void main(String[] args) {
                System.out.println("hi");
            }
        }
        // endregion
    """.trimIndent()

    @Test
    fun filesAreFoundByTheirExtensionsAndNames() {
        assertSame(JavaModule, LanguageModule.of(JavaLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("Demo.java", "src/main/java/a/B.jav")) assertSame(JavaLanguage, Language.forFile(name), name)
        assertSame(Language.PLAIN, Language.forFile("Demo.java.bak"), "a whole extension, not a part of one")
    }

    private fun spans(language: Language, text: String): List<Pair<String, String>> {
        val lexer = language.lexer()
        var state = lexer.start
        val spans = ArrayList<Pair<String, String>>()
        for (line in text.lines()) {
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val data = out.toArray()
            for (i in data.indices step 3) spans += line.substring(data[i], data[i + 1]) to HighlightKey.byId(data[i + 2]).name
        }
        return spans
    }

    @Test
    fun itIsColouredByVsCodesGrammar() {
        val kinds = spans(JavaLanguage, text).groupBy({ it.first }, { it.second })
        assertTrue(kinds.getValue(" region helpers").any { "COMMENT" in it }, "a comment: $kinds")
        assertTrue(kinds.getValue("public").any { "KEYWORD" in it }, "a keyword: $kinds")
        assertTrue(kinds.getValue("hi").any { "STRING" in it }, "a string: $kinds")
    }

    private fun folds(text: String): List<Pair<Int, Int>> {
        val starts = text.split('\n').runningFold(0) { at, line -> at + line.length + 1 }
        fun line(offset: Int) = starts.indexOfLast { it <= offset }
        return JavaLanguage.folding.regions(text).map { line(it.start) to line(it.end) }.sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun itFolds() {
        assertEquals(listOf(2 to 8, 3 to 6, 4 to 5), folds(text))
    }
}
