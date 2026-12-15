package ditto.ide.css

import ditto.ide.LanguageModule
import ditto.ide.code.HighlightKey
import ditto.ide.code.Language
import ditto.ide.code.LineTokens
import ditto.ide.code.Place
import ditto.ide.code.findProgram
import ditto.ide.lsp.LanguageServers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** CSS as its module reads it: found by extension, coloured by VS Code's grammar, indented as VS Code does, answered by vscode-css-language-server. */
class CssModuleTest {
    private val text = "/* The page. */\nbody {\n    color: #333;\n    margin: 0 auto;\n}\n"

    @Test
    fun aStyleSheetIsFoundByItsExtension() {
        assertSame(CssModule, LanguageModule.of(CssLanguage), "found on the class path, as a JVM finds modules")
        assertSame(CssLanguage, Language.forFile("site/main.css"))
    }

    @Test
    fun itIsColouredByVsCodesGrammar() {
        val lexer = CssLanguage.lexer()
        var state = lexer.start
        val spans = ArrayList<Pair<String, String>>()
        for (line in text.lines()) {
            val out = LineTokens()
            state = lexer.line(line, state, out)
            val data = out.toArray()
            for (i in data.indices step 3) spans += line.substring(data[i], data[i + 1]) to HighlightKey.byId(data[i + 2]).name
        }
        val kinds = spans.groupBy({ it.first }, { it.second })
        assertEquals("DEFAULT_IDENTIFIER+DEFAULT_CLASS_NAME", kinds["body"]?.single(), "a selector")
        assertEquals("DEFAULT_PREDEFINED_SYMBOL", kinds["color"]?.single(), "a property")
        assertTrue(kinds[" The page. "]?.single()?.contains("BLOCK_COMMENT") == true, "a comment: ${kinds[" The page. "]}")
    }

    @Test
    fun itIndentsAfterAnOpenBrace() {
        assertTrue(CssLanguage.indentsAfter("body {"))
        assertFalse(CssLanguage.indentsAfter("a { color: red }"))
    }

    @Test
    fun theServerFindsProblemsAndCompletes(): Unit = runBlocking {
        Assumptions.assumeTrue(findProgram("vscode-css-language-server") != null, "vscode-css-language-server")
        val dir = Files.createTempDirectory("css-server")
        val servers = LanguageServers(CssLanguageServer)
        try {
            val sheet = dir.resolve("main.css")
            val source = "body {\n    colr: red;\n    col\n}\n"
            Files.writeString(sheet, source)
            val file = sheet.filePath
            val server = assertNotNull(servers.startIn(dir.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(file, source)
            val problems = withTimeout(60_000) { server.problems(file).first { found -> found.any { it.start.line == 1 } } }
            assertTrue(problems.any { "colr" in it.message || "property" in it.message.lowercase() }, problems.joinToString { it.message })
            val labels = server.completion(file, Place(2, 7)).map { it.label }
            assertTrue("color" in labels, "completion: $labels")
        } finally {
            servers.closeAll()
            dir.toFile().deleteRecursively()
        }
    }
}
