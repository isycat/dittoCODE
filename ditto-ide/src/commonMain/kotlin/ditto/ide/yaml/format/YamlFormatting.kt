// Ported from Prettier 3.9.9 (prettier/prettier, MIT, Copyright James Long and contributors) as yaml-language-server
// 2.0.0 (redhat-developer/yaml-language-server, MIT, Copyright Red Hat, Inc. and Adam Voss) runs it for redhat.vscode-yaml
// 2.0.0, with the parser Prettier uses: yaml-unist-parser 3.2.0 (MIT, Copyright Ika) over yaml 2.9.0 (eemeli/yaml, ISC,
// Copyright Eemeli Aro). Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.yaml.format


/**
 * [text] as Red Hat's YAML extension formats YAML for VS Code's Format Document with its default settings: Prettier's
 * YAML printer with `singleQuote` off, `bracketSpacing` on, `proseWrap: "preserve"`, `printWidth` 80, trailing commas
 * in broken flow collections, and [tabWidth] the editor's indent. The whole text is replaced with `\n` line breaks;
 * a text that does not parse throws an [IllegalArgumentException] naming where.
 */
fun formatYaml(text: String, tabWidth: Int): String {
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
    return if (bom) "\uFEFF$formatted" else formatted
}

private const val PRINT_WIDTH = 80

private val LINE_BREAK = Regex("\r\n?")
