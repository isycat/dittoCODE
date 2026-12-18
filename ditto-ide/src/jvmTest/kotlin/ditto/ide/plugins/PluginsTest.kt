package ditto.ide.plugins

import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.PlainLexer
import ditto.ide.code.Place
import ditto.ide.code.Programs
import ditto.ide.textmate.Grammars
import ditto.ide.textmate.TextMateTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import toolkit.files.filePath
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A plugin directory, as a person drops one in `~/.dittocode/plugins`: a VS Code language extension's `package.json`,
 * grammar and language configuration, with dittoCODE's `dittocode` section naming Go's server (gopls) and formatter
 * (gofmt). Read, it brings Go: its files, comments, brackets and folding; its colours; its formatting; its analysis.
 */
class PluginsTest {
    private val root: Path = Files.createTempDirectory("plugins")

    @AfterEach
    fun removeIt() {
        root.toFile().deleteRecursively()
    }

    @Test fun editorClaimsOnlyDeclaredFileTypesWithoutLoadingJars() {
        val dir = Files.createDirectory(root.resolve("editor"))
        val manifest = dir.resolve("package.json")
        Files.writeString(manifest, """{"dittocode":{"editorJars":["editor.jar"],"editorExtensions":[".Model","model","*",""]}}""")
        val plugin = Plugins.read(listOf(root.filePath)).single()
        assertEquals(listOf("model"), plugin.editorExtensions)
        assertTrue(plugin.edits(root.resolve("A.MODEL").filePath))
        assertTrue(!plugin.edits(root.resolve("A.model.txt").filePath))
        assertTrue(!plugin.edits(root.resolve("README").filePath))
        Files.writeString(manifest, """{"dittocode":{"editorExtensions":["model"]}}""")
        assertTrue(Plugins.read(listOf(root.filePath)).single().editorExtensions.isEmpty())
    }

    private fun goPlugin(): Path {
        val dir = Files.createDirectories(root.resolve("go-1.0.0"))
        Files.writeString(
            dir.resolve("package.json"),
            """
            {
              // Comments and trailing commas, as VS Code reads its manifests.
              "name": "go", "displayName": "Go", "version": "1.0.0",
              "contributes": {
                "languages": [{ "id": "go", "aliases": ["Go", "golang"], "extensions": [".go"], "filenames": ["go.work"], "configuration": "./language-configuration.json" }],
                "grammars": [{ "language": "go", "scopeName": "source.go", "path": "./syntaxes/go.tmLanguage.json" }],
              },
              "dittocode": {
                "languageServers": [{ "languages": ["go"], "command": ["gopls"], "settings": { "gopls": { "staticcheck": false } } }],
                "formatters": [{ "languages": ["go"], "command": ["gofmt"] }],
              },
            }
            """.trimIndent(),
        )
        Files.writeString(
            dir.resolve("language-configuration.json"),
            """
            {
              "comments": { "lineComment": { "comment": "//" }, "blockComment": ["/*", "*/"] },
              "brackets": [["{", "}"], ["[", "]"], ["(", ")"]],
              "autoClosingPairs": [{ "open": "{", "close": "}" }, ["\"", "\""], { "open": "`", "close": "`" }],
              "surroundingPairs": [["_", "_"]],
              "folding": { "markers": { "start": "^\\s*//\\s*#?region\\b", "end": "^\\s*//\\s*#?endregion\\b" } },
              "indentationRules": { "increaseIndentPattern": "^.*(\\bcase\\b.*:|\\bdefault\\b:)\\s*$" },
            }
            """.trimIndent(),
        )
        Files.createDirectories(dir.resolve("syntaxes"))
        Files.writeString(
            dir.resolve("syntaxes/go.tmLanguage.json"),
            """{ "scopeName": "source.go", "patterns": [{ "match": "\\b(func|package)\\b", "name": "keyword.go" }, { "match": "//.*", "name": "comment.line.go" }] }""",
        )
        return dir
    }

    @Test
    fun aPluginBringsItsLanguageAsItsConfigurationSays() {
        goPlugin()
        Files.createDirectories(root.resolve("broken")).resolve("package.json").let { Files.writeString(it, "{ not json") }
        val plugins = Plugins.read(listOf(root.filePath))
        assertEquals(listOf("Go"), plugins.map { it.name }, "the one whose manifest does not read is left out")
        val module = assertNotNull(Plugins.modules(plugins, known = emptyList()).single())
        val go = module.languages.single()
        assertEquals("go", go.id)
        assertEquals("Go", go.displayName)
        assertEquals(listOf("go"), go.extensions)
        assertEquals(listOf("go.work"), go.fileNames)
        assertEquals("//", go.lineComment)
        assertEquals("/*" to "*/", go.blockComment)
        assertEquals("{}[]()", go.brackets)
        assertEquals("\"`", go.quotes)
        assertEquals("_", go.surrounds)
        assertTrue(go.indentsAfter("    case 1:"))
        assertTrue(!go.indentsAfter("    x := 1"))
        val folds = assertNotNull(go.folding).regions("// region a\nx\n// endregion\n")
        assertEquals(1, folds.size, "folded by its markers: $folds")
    }

    @Test
    fun itsGrammarColoursItsLanguage() {
        goPlugin()
        val plugins = Plugins.read(listOf(root.filePath))
        val grammars = Grammars.load(listOf(Grammars.bundled()) + Grammars.plugins(plugins))
        assertEquals("source.go", grammars.scopeOf("go"))
        val grammar = assertNotNull(grammars.grammar(grammars.registry(TextMateTheme.create(emptyList())), "go"))
        val tokens = grammar.tokenizeLineScopes("func main() // done", null).tokens
        assertEquals("source.go keyword.go", tokens.first().second?.scopeNames()?.joinToString(" "))
        assertEquals("source.go comment.line.go", tokens.last().second?.scopeNames()?.joinToString(" "))
    }

    @Test
    fun aPluginAddsItsServerAndFormatterToALanguageTheEditorHas() {
        goPlugin()
        val known = object : Language("go", "Go", "go") { override fun lexer(): Lexer = PlainLexer }
        val module = assertNotNull(Plugins.modules(Plugins.read(listOf(root.filePath)), listOf(known)).single())
        assertTrue(module.languages.isEmpty(), "the language is the editor's own")
        assertTrue(module.serves(known))
        assertNotNull(module.formatter(known))
        assertNotNull(module.servers(known))
        val other = object : Language("rust", "Rust", "rs") { override fun lexer(): Lexer = PlainLexer }
        assertTrue(!module.serves(other))
        assertNull(module.formatter(other))
    }

    @Test
    fun itsFormatterFormats() {
        Assumptions.assumeTrue(Programs.run(listOf(Programs.tool("gofmt")), null, input = ByteArray(0)) != null, "gofmt")
        goPlugin()
        val module = Plugins.modules(Plugins.read(listOf(root.filePath)), emptyList()).single()
        val formatter = assertNotNull(module.formatter(module.languages.single()))
        assertEquals("package main\n\nfunc main() {\n}\n", formatter.format("package main\nfunc  main(){\n}\n", null, "\t").getOrThrow())
    }

    @Test
    fun itsServerAnswers() = runBlocking {
        Assumptions.assumeTrue(Programs.tool("gopls") != "gopls", "gopls")
        goPlugin()
        val module = Plugins.modules(Plugins.read(listOf(root.filePath)), emptyList()).single()
        val servers = assertNotNull(module.servers(module.languages.single()))
        val project = Files.createDirectories(root.resolve("project"))
        try {
            Files.writeString(project.resolve("go.mod"), "module fixture\n\ngo 1.21\n")
            val main = project.resolve("main.go")
            val source = "package main\n\nfunc addOne(x int) int {\n\treturn x + 1\n}\n\nfunc main() {\n\tvar wrong int = \"text\"\n\t_ = addOne(wrong)\n}\n"
            Files.writeString(main, source)
            val server = assertNotNull(servers.startIn(project.filePath))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(main.filePath, source)
            val problems = withTimeout(120_000) { server.problems(main.filePath).first { found -> found.any { it.error } } }
            assertEquals(7, problems.first { it.error }.start.line, problems.joinToString { "${it.start}: ${it.message}" })
            assertEquals(Place(2, 5), server.definition(main.filePath, Place(8, 6))?.place)
            assertEquals(listOf("addOne", "main"), server.outline(main.filePath).map { it.name })
        } finally {
            servers.closeAll()
        }
    }
}
