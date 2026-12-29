package ditto.ide.python

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Python as its module reads it: found by extension, coloured by VS Code's grammar, folded, its declarations listed. */
class PythonModuleTest {
    @Test
    fun itIsFoundByItsNames() {
        assertSame(PythonModule, LanguageModule.of(PythonLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("a.py", "src/a.pyi", "SConstruct")) assertSame(PythonLanguage, Language.forFile(name), name)
        assertFalse(PythonModule.runner(PythonLanguage, "python")!!.contained)
    }

    @Test
    fun itIsColouredByVsCodesGrammar() {
        val kinds = HashMap<String, String>()
        val lexer = PythonLanguage.lexer()
        var state = lexer.start
        for (line in "# note\ndef area(r):\n    return 'x' + 3".lines()) {
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val data = out.toArray()
            for (i in data.indices step 3) kinds[line.substring(data[i], data[i + 1])] = HighlightKey.byId(data[i + 2]).name
        }
        for ((text, kind) in listOf(" note" to "COMMENT", "def" to "KEYWORD", "area" to "FUNCTION_DECLARATION", "return" to "KEYWORD", "x" to "STRING", "3" to "NUMBER")) {
            assertTrue(kind in kinds[text].orEmpty(), "$text: ${kinds[text]} of $kinds")
        }
    }

    @Test
    fun enterStepsInAfterWhatOpensABlock() {
        for (line in listOf("def f(x):", "    if a and b:", "async def g():  ", "else:", "x = [")) assertTrue(PythonLanguage.indentsAfter(line), line)
        for (line in listOf("x = 1", "d[1:2]", "lambda: 3", "define:")) assertFalse(PythonLanguage.indentsAfter(line), line)
    }

    @Test
    fun itsClassesAndFunctionsAreListed() {
        val text = "\"\"\"doc\ndef no():\n\"\"\"\nclass A(B):\n    x = '''one'''\n    def f(self):\n        def inner(): pass\n    async def g(self): ...\n\ndef h():\n    # def not_this():\n    pass\n"
        fun tree(nodes: List<ditto.ide.StructureNode>): String = nodes.joinToString(" ") { it.name + it.start.line + if (it.children.isEmpty()) "" else "(" + tree(it.children) + ")" }
        assertEquals("A3(f5(inner6) g7) h9", tree(PythonModule.declarations(text)))
    }

    @Test
    fun anEnvironmentOfTheDirectoryOrOneAboveItComesFirst() {
        val directory = Files.createTempDirectory("ditto-python")
        try {
            val windows = ditto.ide.Disk.windows
            val environment = directory.resolve("project/.venv")
            val program = environment.resolve(if (windows) "Scripts/python.exe" else "bin/python")
            program.parent.createDirectories()
            program.writeText("")
            val notes = directory.resolve("project/docs/notes").createDirectories()
            assertFalse(listOf(program.toString()) in PythonRunner.commands(notes.filePath), "a directory so named is none")
            environment.resolve("pyvenv.cfg").writeText("")
            assertEquals(listOf(program.toString()), PythonRunner.commands(notes.filePath).first())
        } finally {
            directory.toFile().deleteRecursively()
        }
    }
}
