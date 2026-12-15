package ditto.ide.makefile

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Makefiles as their module reads them: found by name, coloured by VS Code's make grammar, folded, their targets listed. */
class MakefileModuleTest {
    private val text = """
        # Build the tool.
        CC := gcc
        CFLAGS = -O2 -Wall

        .PHONY: all clean
        all: tool docs

        tool: main.o util.o
        	${'$'}(CC) ${'$'}(CFLAGS) -o ${'$'}@ ${'$'}^

        %.o: %.c
        	${'$'}(CC) -c ${'$'}< -o ${'$'}@

        clean:
        	rm -f tool *.o
    """.trimIndent()

    @Test
    fun aMakefileIsFoundByItsNameAndItsExtension() {
        assertSame(MakefileModule, LanguageModule.of(MakefileLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("Makefile", "makefile", "GNUmakefile", "src/Makefile", "rules.mk", "build.mak")) assertSame(MakefileLanguage, Language.forFile(name), name)
        assertSame(Language.PLAIN, Language.forFile("Makefile.txt"), "a whole name, not a part of one")
    }

    private fun spans(text: String): List<Pair<String, String>> {
        val lexer = MakefileLanguage.lexer()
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
        val kinds = spans(text).groupBy({ it.first }, { it.second })
        assertEquals("DEFAULT_LINE_COMMENT+DEFAULT_LINE_COMMENT", kinds[" Build the tool."]?.single())
        assertEquals(setOf("DEFAULT_LOCAL_VARIABLE", "DEFAULT_STRING+DEFAULT_LOCAL_VARIABLE"), kinds["CC"]?.toSet(), "a variable, and one used in a recipe")
        assertEquals("DEFAULT_IDENTIFIER+DEFAULT_CLASS_NAME+DEFAULT_FUNCTION_DECLARATION", kinds["tool"]?.single(), "a target")
        assertEquals("DEFAULT_FUNCTION_CALL", kinds[".PHONY"]?.single(), "a special target")
        assertEquals(listOf("DEFAULT_LOCAL_VARIABLE", "DEFAULT_LOCAL_VARIABLE"), kinds["${'$'}@"], "automatic variables")
    }

    @Test
    fun itFoldsByIndentationAsVsCodeDoes() {
        // A rule's line folds its recipe and the blank lines after it, up to the next line as little indented.
        assertEquals(listOf(7 to 9, 10 to 12, 13 to 14), folds(MakefileLanguage.folding, text))
        assertEquals(listOf(), folds(IndentFolding(), "a:\n\n"), "nothing indented, nothing folds")
        val markers = IndentFolding(markers = Regex("^\\s*#\\s*region\\b") to Regex("^\\s*#\\s*endregion\\b"))
        assertEquals(listOf(0 to 3), folds(markers, "# region\nA = 1\nB = 2\n# endregion\n"), "a marker folds to its end marker, whatever the indentation")
    }

    /** [folding]'s regions in [text], as their first and last lines. */
    private fun folds(folding: IndentFolding, text: String): List<Pair<Int, Int>> {
        val starts = text.split('\n').runningFold(0) { at, line -> at + line.length + 1 }
        fun line(offset: Int) = starts.indexOfLast { it <= offset }
        return folding.regions(text).map { line(it.start) to line(it.end) }
    }

    @Test
    fun itsTargetsAreItsStructure() {
        assertEquals(listOf(".PHONY", "all", "tool", "%.o", "clean"), MakefileModule.targets(text).map { it.name })
        assertEquals(listOf(), MakefileModule.targets("X := a:b\nY ::= c\n\tcp a:b c\n").map { it.name }, "assignments and recipes are no rules")
        assertEquals(listOf("a", "b"), MakefileModule.targets("a b: c\n").map { it.name })
        assertEquals(listOf("x"), MakefileModule.targets("x: y \\\n  z: w\n").map { it.name }, "a continued line is the rule's")
    }
}
