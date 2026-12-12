// Ported from Prettier 3.9.9 (prettier/prettier, MIT, Copyright James Long and contributors) as yaml-language-server
// 2.0.0 (redhat-developer/yaml-language-server, MIT, Copyright Red Hat, Inc. and Adam Voss) runs it for redhat.vscode-yaml
// 2.0.0, with the parser Prettier uses: yaml-unist-parser 3.2.0 (MIT, Copyright Ika) over yaml 2.9.0 (eemeli/yaml, ISC,
// Copyright Eemeli Aro). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.withContext
import ditto.ide.code.CodeActions
import ditto.ide.code.CodeFormat

/**
 * YAML's formatter, as Red Hat's YAML extension formats YAML for VS Code's Format Document with its default settings:
 * Prettier's YAML printer with `singleQuote` off, `bracketSpacing` on, `proseWrap: "preserve"`, `printWidth` 80,
 * trailing commas in broken flow collections, and `tabWidth` the editor's indent (its tab size where it indents with
 * tabs, as YAML cannot: the extension passes no `useTabs`). The whole text is replaced with `\n` line breaks; a text
 * that does not parse is a failure and stays as it is.
 */
object YamlFormat : CodeFormat.Formatter {
    override val name = "Red Hat's YAML formatter (Prettier)"

    // One format at a time, off the interface's thread.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val dispatcher = Dispatchers.Default.limitedParallelism(1)
    private val warming = CoroutineScope(SupervisorJob() + dispatcher)

    override fun format(text: String, file: toolkit.files.FilePath?, indent: String): Result<String> = runCatching {
        formatYaml(text, if (indent == "\t") CodeActions.TAB_SIZE else indent.length.coerceAtLeast(1))
    }

    override suspend fun formatOffThread(text: String, file: toolkit.files.FilePath?, indent: String): Result<Pair<String, List<CodeFormat.Edit>>> = withContext(dispatcher) {
        format(text, file, indent).map { it to CodeFormat.edits(text, it) }
    }

    override fun reason(failure: Throwable): String = "the YAML formatter failed (${failure.message ?: failure::class.simpleName})"

    override fun warm() {
        warming.launch { format("a: [b, c]\n", null, "  ") }
    }
}
