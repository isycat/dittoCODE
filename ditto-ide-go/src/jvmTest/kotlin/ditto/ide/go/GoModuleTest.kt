package ditto.ide.go

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GoModuleTest {
    private val text = """
        package main

        // region main
        import "fmt"

        func main() {
            fmt.Println("hi")
        }
        // endregion
    """.trimIndent()

    @Test
    fun filesAreFoundByTheirExtensionsAndNames() {
        assertSame(GoModule, LanguageModule.of(GoLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("main.go", "src/server/handler.go", "go.mod", "app/go.work")) assertSame(GoLanguage, Language.forFile(name), name)
        assertSame(Language.PLAIN, Language.forFile("main.go.txt"), "a whole extension, not a part of one")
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
        val kinds = spans(GoLanguage, text).groupBy({ it.first }, { it.second })
        assertTrue(kinds.getValue(" region main").any { "COMMENT" in it }, "a comment: $kinds")
        assertTrue(kinds.getValue("func").any { "KEYWORD" in it }, "a keyword: $kinds")
        assertTrue(kinds.getValue("hi").any { "STRING" in it }, "a string: $kinds")
    }

    private fun folds(text: String): List<Pair<Int, Int>> {
        val starts = text.split('\n').runningFold(0) { at, line -> at + line.length + 1 }
        fun line(offset: Int) = starts.indexOfLast { it <= offset }
        return GoLanguage.folding.regions(text).map { line(it.start) to line(it.end) }.sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun itFolds() {
        assertEquals(listOf(2 to 8, 5 to 6), folds(text))
    }
}
