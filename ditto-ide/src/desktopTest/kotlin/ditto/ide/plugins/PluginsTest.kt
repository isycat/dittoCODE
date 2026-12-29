package ditto.ide.plugins

import ditto.ide.Disk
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
import kotlinx.serialization.json.JsonPrimitive
import toolkit.files.FilePath
import toolkit.files.systemFiles
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A plugin directory, as a person drops one in `~/.dittocode/plugins`: a VS Code language extension's `package.json`,
 * grammar and language configuration, with dittoCODE's `dittocode` section naming Go's server (gopls) and formatter
 * (gofmt). Read, on the JVM and natively alike, it brings Go: its files, comments, brackets and folding; its colours; its formatting; its analysis.
 */
class PluginsTest {
    private val root: FilePath = runBlocking { systemFiles.temporaryDirectory("plugins") }

    @AfterTest
    fun removeIt() {
        Disk.deleteTree(root)
    }

    @Test fun editorClaimsOnlyDeclaredFileTypesWithoutLoadingJars() {
        val dir = directory("editor")
        val manifest = dir.resolve("package.json")
        Disk.write(manifest, """{"dittocode":{"editorJars":["editor.jar"],"editorExtensions":[".Model","model","*",""]}}""")
        val plugin = Plugins.read(listOf(root)).single()
        assertEquals(listOf("model"), plugin.editorExtensions)
        assertTrue(plugin.edits(root.resolve("A.MODEL")))
        assertTrue(!plugin.edits(root.resolve("A.model.txt")))
        assertTrue(!plugin.edits(root.resolve("README")))
        Disk.write(manifest, """{"dittocode":{"editorExtensions":["model"]}}""")
        assertTrue(Plugins.read(listOf(root)).single().editorExtensions.isEmpty())
    }

    private fun directory(path: String): FilePath = root.resolve(path).also(Disk::makeDirectories)

    private fun goPlugin(): FilePath {
        val dir = directory("go-1.0.0")
        Disk.write(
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
        Disk.write(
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
        Disk.makeDirectories(dir.resolve("syntaxes"))
        Disk.write(
            dir.resolve("syntaxes/go.tmLanguage.json"),
            """{ "scopeName": "source.go", "patterns": [{ "match": "\\b(func|package)\\b", "name": "keyword.go" }, { "match": "//.*", "name": "comment.line.go" }] }""",
        )
        return dir
    }

    @Test
    fun aPluginBringsItsLanguageAsItsConfigurationSays() {
        goPlugin()
        Disk.write(directory("broken").resolve("package.json"), "{ not json")
        val plugins = Plugins.read(listOf(root))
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
        val plugins = Plugins.read(listOf(root))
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
        val module = assertNotNull(Plugins.modules(Plugins.read(listOf(root)), listOf(known)).single())
        assertTrue(module.languages.isEmpty(), "the language is the editor's own")
        assertTrue(module.serves(known))
        assertNotNull(module.formatter(known))
        assertNotNull(module.servers(known))
        val other = object : Language("rust", "Rust", "rs") { override fun lexer(): Lexer = PlainLexer }
        assertTrue(!module.serves(other))
        assertNull(module.formatter(other))
    }

    @Test
    fun pluginsOfOneLanguageAddToEachOther() {
        goPlugin()
        // One names the language again, as an extension written for VS Code must; the other only serves it. Both are read
        // before and after the one that brings it.
        val language = """"contributes": { "languages": [{ "id": "go", "extensions": [".go"] }] }"""
        fun formatter(name: String) = """"dittocode": { "formatters": [{ "languages": ["go"], "command": ["$name"] }] }"""
        for (name in listOf("a", "z")) {
            Disk.write(directory("$name-serves").resolve("package.json"), "{ ${formatter("$name-format")} }")
            Disk.write(directory("$name-again").resolve("package.json"), "{ $language, ${formatter("$name-again")} }")
        }
        val modules = Plugins.modules(Plugins.read(listOf(root)), emptyList())
        val go = modules.flatMap { it.languages }.single()
        assertEquals(listOf("a-again", "a-format", "gofmt", "z-again", "z-format"), modules.filter { it.serves(go) }.map { it.formatter(go)?.name })
    }

    @Test
    fun thePersonsCopyOfAPluginStandsForTheOneShipped() {
        fun plugin(at: String, manifest: String) = Disk.write(directory(at).resolve("package.json"), manifest)
        plugin("shipped/zig-1.0", """{ "publisher": "Zig", "name": "zig", "version": "1.0" }""")
        plugin("shipped/other", """{ "publisher": "other", "name": "zig" }""")
        plugin("home/zig-2.0", """{ "publisher": "zig", "name": "zig", "version": "2.0" }""")
        val plugins = Plugins.read(listOf(root.resolve("shipped"), root.resolve("home"), root.resolve("missing")))
        assertEquals(listOf("other", "zig-2.0"), plugins.map { it.directory.name })
    }

    @Test
    fun itsPatternsAreReadAsVsCodeWritesThem() {
        val dir = directory("c")
        Disk.write(dir.resolve("package.json"), """{ "contributes": { "languages": [{ "id": "c-like", "configuration": "./c.json" }], "grammars": [{ "language": "c-like", "scopeName": "source.c-like", "path": "./c.tmLanguage" }] } }""")
        // VS Code's own patterns, for JavaScript and for Python.
        Disk.write(dir.resolve("c.json"), """{ "indentationRules": { "increaseIndentPattern": { "pattern": "^((?!\\/\\/).)*(\\{([^}\"'`/]*|(\\t|[ ])*\\/\\/.*)|\\([^)\"'`/]*|\\[[^\\]\"'`/]*)${'$'}" } }, "folding": { "offSide": true, "markers": { "start": "^\\s*#\\s*region\\b", "end": "^\\s*#\\s*endregion\\b" } } }""")
        Disk.write(dir.resolve("c.tmLanguage"), """<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict><key>scopeName</key><string>source.c-like</string><key>patterns</key><array><dict><key>match</key><string>(?&lt;=\s)if(?=\()</string><key>name</key><string>keyword.if</string></dict></array></dict></plist>""")
        val plugins = Plugins.read(listOf(root))
        val language = Plugins.modules(plugins, emptyList()).single().languages.single()
        assertEquals(listOf(true, true, false, false), listOf("if (a) {", "call(", "// if {", "a = 1").map(language::indentsAfter))
        assertEquals(1, assertNotNull(language.folding).regions("# region a\nx\n# endregion\n").size)
        val grammars = Grammars.load(Grammars.plugins(plugins))
        val grammar = assertNotNull(grammars.grammar(grammars.registry(TextMateTheme.create(emptyList())), "c-like"))
        assertEquals(listOf("source.c-like", "source.c-like keyword.if", "source.c-like"), grammar.tokenizeLineScopes("  if(a)", null).tokens.map { it.second?.scopeNames()?.joinToString(" ") })
    }

    @Test
    fun itsFormatterFormats() {
        if (Programs.tool("gofmt") == "gofmt") return println("skipped: no gofmt on the PATH")
        goPlugin()
        val module = Plugins.modules(Plugins.read(listOf(root)), emptyList()).single()
        val formatter = assertNotNull(module.formatter(module.languages.single()))
        assertEquals("package main\n\nfunc main() {\n}\n", formatter.format("package main\nfunc  main(){\n}\n", null, "\t").getOrThrow())
    }

    @Test
    fun itsServerAnswers() = runBlocking {
        if (Programs.tool("gopls") == "gopls") return@runBlocking println("skipped: no gopls on the PATH")
        goPlugin()
        val module = Plugins.modules(Plugins.read(listOf(root)), emptyList()).single()
        val servers = assertNotNull(module.servers(module.languages.single()))
        val project = directory("project")
        try {
            Disk.write(project.resolve("go.mod"), "module fixture\n\ngo 1.21\n")
            val main = project.resolve("main.go")
            val source = "package main\n\nfunc addOne(x int) int {\n\treturn x + 1\n}\n\nfunc main() {\n\tvar wrong int = \"text\"\n\t_ = addOne(wrong)\n}\n"
            Disk.write(main, source)
            val server = assertNotNull(servers.startIn(project))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(main, source)
            val problems = withTimeout(120_000) { server.problems(main).first { found -> found.any { it.error } } }
            assertEquals(7, problems.first { it.error }.start.line, problems.joinToString { "${it.start}: ${it.message}" })
            assertEquals(Place(2, 5), server.definition(main, Place(8, 6))?.place)
            assertEquals(listOf("addOne", "main"), server.outline(main).map { it.name })
        } finally {
            servers.closeAll()
        }
    }

    /**
     * Self-contained drop-in plugin exercising language configuration, TextMate grammar, external formatter, and LSP
     * server on JVM and native across Windows, Linux, and macOS without requiring optional third-party tools on PATH.
     */
    @Test
    fun aDropInPluginColoursFormatsAndAnalysesEndToEnd() = runBlocking {
        val java = javaProgram()
        val dir = directory("toy-1.0.0")
        val formatterScript = dir.resolve("ToyFormatter.java")
        val serverScript = dir.resolve("ToyServer.java")
        Disk.write(formatterScript, TOY_FORMATTER)
        Disk.write(serverScript, TOY_SERVER)
        Disk.write(
            dir.resolve("package.json"),
            """
            {
              "name": "toy", "displayName": "Toy", "version": "1.0.0",
              "contributes": {
                "languages": [{ "id": "toy", "aliases": ["Toy"], "extensions": [".toy"], "configuration": "./language-configuration.json" }],
                "grammars": [{ "language": "toy", "scopeName": "source.toy", "path": "./syntaxes/toy.tmLanguage.json" }]
              },
              "dittocode": {
                "languageServers": [{ "languages": ["toy"], "name": "toy-lsp", "command": [${jsonString(java)}, ${jsonString(Programs.systemPath(serverScript))}] }],
                "formatters": [{ "languages": ["toy"], "name": "toy-fmt", "command": [${jsonString(java)}, ${jsonString(Programs.systemPath(formatterScript))}, "${'$'}{tabSize}", "${'$'}{insertSpaces}", "${'$'}{file}"] }]
              }
            }
            """.trimIndent(),
        )
        Disk.write(
            dir.resolve("language-configuration.json"),
            """
            {
              "comments": { "lineComment": "#", "blockComment": ["/*", "*/"] },
              "brackets": [["{", "}"], ["(", ")"]],
              "autoClosingPairs": [["\"", "\""]],
              "folding": { "markers": { "start": "^\\s*#\\s*region\\b", "end": "^\\s*#\\s*endregion\\b" } }
            }
            """.trimIndent(),
        )
        Disk.makeDirectories(dir.resolve("syntaxes"))
        Disk.write(
            dir.resolve("syntaxes/toy.tmLanguage.json"),
            """{ "scopeName": "source.toy", "patterns": [{ "match": "\\b(fn|let)\\b", "name": "keyword.toy" }, { "match": "#.*", "name": "comment.line.toy" }] }""",
        )

        val plugins = Plugins.read(listOf(root))
        val module = assertNotNull(Plugins.modules(plugins, known = emptyList()).single())
        val toy = module.languages.single()
        assertEquals("toy", toy.id)
        assertEquals(listOf("toy"), toy.extensions)
        assertEquals("#", toy.lineComment)
        assertEquals(1, assertNotNull(toy.folding).regions("# region top\nx\n# endregion\n").size)

        val grammars = Grammars.load(Grammars.plugins(plugins))
        val grammar = assertNotNull(grammars.grammar(grammars.registry(TextMateTheme.create(emptyList())), "toy"))
        val tokens = grammar.tokenizeLineScopes("fn addOne() # doc", null).tokens
        assertEquals("source.toy keyword.toy", tokens.first().second?.scopeNames()?.joinToString(" "))
        assertEquals("source.toy comment.line.toy", tokens.last().second?.scopeNames()?.joinToString(" "))

        val project = directory("toy-project")
        val main = project.resolve("main.toy")
        val source = "fn addOne(x) {\n  x + 1\n}\nfn main() {\n  let y = addOne(1)\n}\n"
        Disk.write(main, source)

        val formatter = assertNotNull(module.formatter(toy))
        assertEquals("toy-fmt", formatter.name)
        assertEquals(
            "fn addOne(x) {\n  x + 1\n}\n# main.toy 2 true\n",
            formatter.format("fn  addOne(x) {\n  x + 1   \n}\n", main, "  ").getOrThrow(),
        )

        val servers = assertNotNull(module.servers(toy))
        var server: ditto.ide.lsp.LanguageServerClient? = null
        try {
            server = assertNotNull(servers.startIn(project))
            assertTrue(server.started(), server.failure ?: "started")
            server.opened(main, source)
            val problems = withTimeout(60_000) { server.problems(main).first { found -> found.any { it.error } } }
            assertEquals(3, problems.first { it.error }.start.line, problems.joinToString { "${it.start}: ${it.message}" })
            val def = assertNotNull(server.definition(main, Place(4, 10)))
            assertEquals(main.name, def.file.name)
            assertEquals(Place(0, 3), def.place)
            assertEquals(listOf("addOne", "main"), server.outline(main).map { it.name })
        } finally {
            servers.closeAll()
            server?.awaitExited()
        }
    }

    private fun jsonString(value: String): String = JsonPrimitive(value).toString()

    private fun javaProgram(): String {
        val home = Disk.environment("JAVA_HOME")
        if (home != null) {
            val bin = FilePath.of(home).resolve("bin").resolve(if (Disk.windows) "java.exe" else "java")
            if (Disk.isFile(bin)) return Programs.systemPath(bin)
        }
        return Programs.tool("java")
    }

    private companion object {
        val TOY_FORMATTER = """
            import java.io.*;
            import java.nio.charset.StandardCharsets;

            class ToyFormatter {
                public static void main(String[] args) throws Exception {
                    String input = new String(System.in.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                    StringBuilder out = new StringBuilder();
                    String[] lines = input.split("\n", -1);
                    int end = lines.length > 0 && lines[lines.length - 1].isEmpty() ? lines.length - 1 : lines.length;
                    for (int i = 0; i < end; i++) {
                        String line = lines[i].replaceAll(" +$", "").replace("fn  ", "fn ");
                        out.append(line).append('\n');
                    }
                    String file = args[2];
                    int slash = Math.max(file.lastIndexOf('/'), file.lastIndexOf('\\'));
                    out.append("# ").append(slash >= 0 ? file.substring(slash + 1) : file)
                       .append(' ').append(args[0]).append(' ').append(args[1]).append('\n');
                    System.out.write(out.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
        """.trimIndent()

        val TOY_SERVER = """
            import java.io.*;
            import java.nio.charset.StandardCharsets;
            import java.util.regex.*;

            class ToyServer {
                static final OutputStream out = System.out;

                static void send(String json) throws IOException {
                    byte[] body = json.getBytes(StandardCharsets.UTF_8);
                    out.write(("Content-Length: " + body.length + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(body);
                    out.flush();
                }

                static String readLine(InputStream in) throws IOException {
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    int b;
                    while ((b = in.read()) != -1) {
                        if (b == '\n') break;
                        if (b != '\r') buf.write(b);
                    }
                    if (b == -1 && buf.size() == 0) return null;
                    return buf.toString(StandardCharsets.UTF_8);
                }

                public static void main(String[] args) throws Exception {
                    InputStream in = new BufferedInputStream(System.in);
                    String lastUri = "";
                    while (true) {
                        int length = 0;
                        String line;
                        while ((line = readLine(in)) != null && !line.isEmpty()) {
                            if (line.toLowerCase().startsWith("content-length:")) {
                                length = Integer.parseInt(line.substring(15).trim());
                            }
                        }
                        if (line == null) return;
                        String msg = new String(in.readNBytes(length), StandardCharsets.UTF_8);
                        Matcher method = Pattern.compile("\"method\":\"([^\"]+)\"").matcher(msg);
                        if (!method.find()) continue;
                        Matcher id = Pattern.compile("\"id\":(\\d+)").matcher(msg);
                        String m = method.group(1);
                        if ("exit".equals(m)) return;
                        if ("textDocument/didOpen".equals(m)) {
                            Matcher uri = Pattern.compile("\"uri\":\"([^\"]+)\"").matcher(msg);
                            if (uri.find()) {
                                lastUri = uri.group(1);
                                send("{\"jsonrpc\":\"2.0\",\"method\":\"textDocument/publishDiagnostics\",\"params\":{\"uri\":\"" + lastUri + "\",\"diagnostics\":[{\"range\":{\"start\":{\"line\":3,\"character\":0},\"end\":{\"line\":3,\"character\":4}},\"severity\":1,\"message\":\"bad value\"}]}}");
                            }
                            continue;
                        }
                        if (!id.find()) continue;
                        String reqId = id.group(1);
                        switch (m) {
                            case "initialize" -> send("{\"jsonrpc\":\"2.0\",\"id\":" + reqId + ",\"result\":{\"capabilities\":{\"textDocumentSync\":1,\"definitionProvider\":true,\"documentSymbolProvider\":true}}}");
                            case "textDocument/definition" -> send("{\"jsonrpc\":\"2.0\",\"id\":" + reqId + ",\"result\":{\"uri\":\"" + lastUri + "\",\"range\":{\"start\":{\"line\":0,\"character\":3},\"end\":{\"line\":0,\"character\":9}}}}");
                            case "textDocument/documentSymbol" -> send("{\"jsonrpc\":\"2.0\",\"id\":" + reqId + ",\"result\":[{\"name\":\"addOne\",\"kind\":12,\"range\":{\"start\":{\"line\":0,\"character\":0},\"end\":{\"line\":2,\"character\":1}},\"selectionRange\":{\"start\":{\"line\":0,\"character\":3},\"end\":{\"line\":0,\"character\":9}}},{\"name\":\"main\",\"kind\":12,\"range\":{\"start\":{\"line\":3,\"character\":0},\"end\":{\"line\":5,\"character\":1}},\"selectionRange\":{\"start\":{\"line\":3,\"character\":3},\"end\":{\"line\":3,\"character\":7}}}]}");
                            default -> send("{\"jsonrpc\":\"2.0\",\"id\":" + reqId + ",\"result\":null}");
                        }
                    }
                }
            }
        """.trimIndent()
    }
}
