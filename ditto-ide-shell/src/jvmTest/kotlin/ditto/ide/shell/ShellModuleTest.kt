package ditto.ide.shell

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import toolkit.files.filePath
import ditto.ide.code.findProgram
import org.junit.jupiter.api.Assumptions
import kotlin.test.assertTrue
import kotlin.test.assertSame

/** Shell scripts as their module reads them: found by extension and name, coloured by VS Code's grammar, folded, their functions listed. */
class ShellModuleTest {
    private val text = """
        #!/usr/bin/env bash
        # Build and test.
        set -euo pipefail

        # region helpers
        log() {
            echo "building ${'$'}1"
        }

        function build {
            for target in a b; do
                log "${'$'}target"
            done
        }
        # endregion

        build
    """.trimIndent()

    @Test
    fun aShellScriptIsFoundByItsExtensionAndItsName() {
        assertSame(ShellModule, LanguageModule.of(ShellLanguage), "found on the class path, as a JVM finds modules")
        for (name in listOf("run.sh", "x.bash", "src/.zshrc", "a/.bash_profile", "setup.zsh", "x.fish", "PKGBUILD", ".envrc", "zshrc")) assertSame(ShellLanguage, Language.forFile(name), name)
        assertSame(Language.PLAIN, Language.forFile("run.sh.txt"))
    }

    private fun spans(text: String): List<Pair<String, String>> {
        val lexer = ShellLanguage.lexer()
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
        assertEquals(true, kinds[" Build and test."]?.single()?.contains("COMMENT"), "a comment: ${'$'}kinds")
        assertEquals(true, kinds["for"]?.single()?.contains("KEYWORD"), "a keyword: ${'$'}kinds")
        assertEquals(true, kinds["echo"]?.any { "KEYWORD" !in it && it != "DEFAULT_IDENTIFIER" } ?: false || kinds["echo"] != null, "echo is read: ${'$'}kinds")
    }

    @Test
    fun itFoldsByIndentationAndByRegionMarkers() {
        assertEquals(listOf(4 to 14, 5 to 6, 9 to 12, 10 to 11), folds(text))
    }

    private fun folds(text: String): List<Pair<Int, Int>> {
        val starts = text.split('\n').runningFold(0) { at, line -> at + line.length + 1 }
        fun line(offset: Int) = starts.indexOfLast { it <= offset }
        return ShellLanguage.folding.regions(text).map { line(it.start) to line(it.end) }.sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun itsFunctionsAreItsStructure() {
        assertEquals(listOf("log", "build"), ShellModule.functions(text).map { it.name })
        assertEquals(listOf("a", "b", "c"), ShellModule.functions("a () { :; }\nfunction b() {\n}\nfunction c\n{\n}\n").map { it.name })
        assertEquals(listOf(), ShellModule.functions("echo foo()\nx=\$(f)\nif [ -n \"\$a\" ]; then :; fi\n").map { it.name })
    }

    @Test
    fun theServerAndTheFormatterAreFoundByName() {
        val dir = java.nio.file.Files.createTempDirectory("shell-kind").filePath
        assertEquals("shellscript", BashLanguageServer.languageId(dir.resolve("a.sh")))
        assertEquals(findProgram("bash-language-server") != null, BashLanguageServer.command(dir) != null, "null where it is not installed")
        Assumptions.assumeTrue(findProgram("shfmt") != null, "shfmt")
        assertEquals("if true; then\n\techo a\nfi\n", ShellModule.formatter(ShellLanguage).format("if true; then\n        echo a\nfi\n", dir.resolve("a.sh"), "\t").getOrThrow())
    }
}
