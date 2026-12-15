package ditto.ide.go

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import toolkit.files.filePath
import ditto.ide.code.findProgram
import org.junit.jupiter.api.Assumptions
import kotlin.test.assertTrue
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
        for (name in listOf("main.go", "src/server/handler.go")) assertSame(GoLanguage, Language.forFile(name), name)
        for (name in listOf("go.mod", "app/go.work")) assertSame(GoModLanguage, Language.forFile(name), name)
        assertSame(GoModule, LanguageModule.of(GoModLanguage))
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

    @Test
    fun aModuleFileIsColouredByItsOwnGrammar() {
        val kinds = spans(GoModLanguage, "module example.com/m // the name\n\ngo 1.22\n\nrequire (\n\tgolang.org/x/tools v0.1.0\n)\nreplace a => ../a\n").groupBy({ it.first }, { it.second })
        for (word in listOf("module", "require", "replace")) assertTrue(kinds.getValue(word).any { "KEYWORD" in it }, "$word: $kinds")
        assertTrue(kinds.entries.any { (text, kind) -> "the name" in text && kind.any { "COMMENT" in it } }, "a comment: $kinds")
        assertTrue(kinds.getValue("v0.1.0").isNotEmpty(), "a version: $kinds")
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

    @Test
    fun gofmtFormatsGoFilesAndLeavesModuleFilesAlone() {
        Assumptions.assumeTrue(findProgram("gofmt") != null, "gofmt")
        val formatter = GoModule.formatter(GoLanguage)
        val dir = java.nio.file.Files.createTempDirectory("go-fmt")
        val messy = "package main\nfunc main(){\nx:=1\n_ = x}\n"
        assertEquals("package main\n\nfunc main() {\n\tx := 1\n\t_ = x\n}\n", formatter.format(messy, dir.resolve("main.go").filePath, "\t").getOrThrow())
        val mod = "module  demo\ngo   1.22\n"
        assertEquals(mod, formatter.format(mod, dir.resolve("go.mod").filePath, "\t").getOrThrow(), "a module file is no Go to gofmt")
    }

    @Test
    fun goplsIsFoundByItsNameAndKnowsModuleFiles() {
        val dir = java.nio.file.Files.createTempDirectory("go-kind").filePath
        assertEquals("go", Gopls.languageId(dir.resolve("a.go")))
        assertEquals("go.mod", Gopls.languageId(dir.resolve("go.mod")))
        assertEquals("go.work", Gopls.languageId(dir.resolve("go.work")))
        assertEquals(findProgram("gopls") != null, Gopls.command(dir) != null, "null where it is not installed")
    }
}
