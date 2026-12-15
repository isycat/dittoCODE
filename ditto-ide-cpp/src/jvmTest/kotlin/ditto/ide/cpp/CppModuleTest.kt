package ditto.ide.cpp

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

class CppModuleTest {
    private val text = """
        #include <string>

        // greets
        namespace demo {
        class Greeter {
        public:
            std::string greet() const { return "hi"; }
        };
        }
    """.trimIndent()

    @Test
    fun filesAreFoundByTheirExtensionsAndNames() {
        assertSame(CppModule, LanguageModule.of(CppLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("main.cpp", "a/b.cc", "x.cxx", "x.hpp", "x.hh", "x.hxx", "util.h", "x.ixx", "x.inl")) assertSame(CppLanguage, Language.forFile(name), name)
        assertSame(Language.PLAIN, Language.forFile("main.cpp.orig"), "a whole extension, not a part of one")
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
        val kinds = spans(CppLanguage, text).groupBy({ it.first }, { it.second })
        assertTrue(kinds.getValue(" greets").any { "COMMENT" in it }, "a comment: $kinds")
        assertTrue(kinds.getValue("return").any { "KEYWORD" in it }, "a keyword: $kinds")
        assertTrue(kinds.getValue("hi").any { "STRING" in it }, "a string: $kinds")
    }

    private fun folds(text: String): List<Pair<Int, Int>> {
        val starts = text.split('\n').runningFold(0) { at, line -> at + line.length + 1 }
        fun line(offset: Int) = starts.indexOfLast { it <= offset }
        return CppLanguage.folding.regions(text).map { line(it.start) to line(it.end) }.sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun itFolds() {
        assertEquals(listOf(3 to 7, 4 to 6), folds(text))
    }

    @Test
    fun clangFormatFormatsItsFiles() {
        Assumptions.assumeTrue(findProgram("clang-format") != null, "clang-format")
        val dir = java.nio.file.Files.createTempDirectory("clang-fmt")
        java.nio.file.Files.writeString(dir.resolve(".clang-format"), "BasedOnStyle: LLVM\n")
        val formatted = CppModule.formatter(CppLanguage).format("int main(){int x=1;return x;}\n", dir.resolve("main.cpp").filePath, "    ").getOrThrow()
        assertEquals("int main() {\n  int x = 1;\n  return x;\n}\n", formatted)
    }

    @Test
    fun clangdIsFoundByItsName() {
        val dir = java.nio.file.Files.createTempDirectory("clangd-kind").filePath
        assertEquals("cpp", ClangdCpp.languageId(dir.resolve("a.cpp")))
        assertEquals(findProgram("clangd") != null, ClangdCpp.command(dir) != null, "null where it is not installed")
    }
}
