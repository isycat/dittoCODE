package ditto.ide.typescript

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TypeScriptModuleTest {
    private val text = """
        // region types
        export interface Point {
            x: number;
            y: number;
        }
        // endregion

        function area(p: Point): string {
            return "ab" + p.x * p.y;
        }
    """.trimIndent()

    @Test
    fun filesAreFoundByTheirExtensionsAndNames() {
        assertSame(TypeScriptModule, LanguageModule.of(TypeScriptLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("a.ts", "src/b.mts", "c.cts")) assertSame(TypeScriptLanguage, Language.forFile(name), name)
        assertSame(TypeScriptReactLanguage, Language.forFile("App.tsx"))
        for (name in listOf("a.js", "b.mjs", "c.cjs", "jakefile")) assertSame(JavaScriptLanguage, Language.forFile(name), name)
        assertSame(JavaScriptReactLanguage, Language.forFile("App.jsx"))
        assertSame(Language.PLAIN, Language.forFile("a.ts.bak"), "a whole extension, not a part of one")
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
        val kinds = spans(TypeScriptLanguage, text).groupBy({ it.first }, { it.second })
        assertTrue(kinds.getValue(" region types").any { "COMMENT" in it }, "a comment: $kinds")
        assertTrue(kinds.getValue("function").any { "KEYWORD" in it }, "a keyword: $kinds")
        assertTrue(kinds.getValue("ab").any { "STRING" in it }, "a string: $kinds")
    }

    private fun folds(text: String): List<Pair<Int, Int>> {
        val starts = text.split('\n').runningFold(0) { at, line -> at + line.length + 1 }
        fun line(offset: Int) = starts.indexOfLast { it <= offset }
        return TypeScriptLanguage.folding.regions(text).map { line(it.start) to line(it.end) }.sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun itFolds() {
        assertEquals(listOf(0 to 5, 1 to 3, 7 to 8), folds(text))
    }

    @Test
    fun javaScriptAndJsxAreColouredToo() {
        val js = "// note\nconst view = <div className=\"a\">{items.map((i) => i)}</div>;\n"
        val kinds = spans(JavaScriptReactLanguage, js).groupBy({ it.first }, { it.second })
        assertTrue(kinds.getValue(" note").any { "COMMENT" in it }, "a comment: $kinds")
        assertTrue(kinds.getValue("const").any { "KEYWORD" in it }, "a keyword: $kinds")
        val plain = spans(JavaScriptLanguage, "let a = 1; // x\n").groupBy({ it.first }, { it.second })
        assertTrue(plain.getValue("let").any { "KEYWORD" in it }, "a keyword: $plain")
    }
}
