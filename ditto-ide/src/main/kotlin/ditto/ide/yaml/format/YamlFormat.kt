// Ported from Prettier 3.9.9 (prettier/prettier, MIT, Copyright James Long and contributors) as yaml-language-server
// 2.0.0 (redhat-developer/yaml-language-server, MIT, Copyright Red Hat, Inc. and Adam Voss) runs it for redhat.vscode-yaml
// 2.0.0, with the parser Prettier uses: yaml-unist-parser 3.2.0 (MIT, Copyright Ika) over yaml 2.9.0 (eemeli/yaml, ISC,
// Copyright Eemeli Aro). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeFormat
import java.nio.file.Path
import java.util.concurrent.Executors

/**
 * YAML's formatter, as Red Hat's YAML extension formats YAML for VS Code's Format Document with its default settings:
 * Prettier's YAML printer with `singleQuote` off, `bracketSpacing` on, `proseWrap: "preserve"`, `printWidth` 80,
 * trailing commas in broken flow collections, and `tabWidth` the editor's indent (its tab size where it indents with
 * tabs, as YAML cannot: the extension passes no `useTabs`). The whole text is replaced with `\n` line breaks; a text
 * that does not parse is a failure and stays as it is.
 */
object YamlFormat : CodeFormat.Formatter {
    override val name = "Red Hat's YAML formatter (Prettier)"

    private const val PRINT_WIDTH = 80

    private val thread = Executors.newSingleThreadExecutor { task -> Thread(task, "ditto-ide-yaml-format").apply { isDaemon = true } }
    private val dispatcher = thread.asCoroutineDispatcher()

    override fun format(text: String, path: Path?, indent: String): Result<String> = runCatching {
        val tabWidth = if (indent == "\t") CodeActions.TAB_SIZE else indent.length.coerceAtLeast(1)
        // Prettier's core: a byte order mark is set aside and put back, line breaks become `\n`.
        val bom = text.startsWith('\uFEFF')
        val source = (if (bom) text.substring(1) else text).replace(LINE_BREAK, "\n")
        val formatted = if (source.all(::isJsWhitespace)) "" else {
            val root = try {
                parseYamlAst(source)
            } catch (error: YamlSyntaxError) {
                val (line, column) = source.substring(0, error.offset.coerceIn(0, source.length)).let { before ->
                    before.count { it == '\n' } + 1 to before.length - before.lastIndexOf('\n')
                }
                throw IllegalArgumentException("${error.message} ($line:$column)", error)
            }
            printDocToString(YamlPrinter(source, tabWidth, bracketSpacing = true).print(root), PRINT_WIDTH)
        }
        if (bom) "\uFEFF$formatted" else formatted
    }

    override suspend fun formatOffThread(text: String, path: Path?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, path, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "the YAML formatter failed (${failure.message ?: failure::class.simpleName})"

    override fun warm() {
        thread.execute { format("a: [b, c]\n", null, "  ") }
    }

    private val LINE_BREAK = Regex("\r\n?")
}
