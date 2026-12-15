package ditto.ide.go

import ditto.ide.LanguageModule
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars

/**
 * Go, as VS Code's Go support knows it: `.go` files, coloured through its grammar, commented with `//` and `/* */`,
 * indented with tabs as gofmt writes it, folded by indentation and by `// region` markers.
 */
object GoLanguage : Language("go", "Go", "go") {
    // The module files too (`go.mod`, `go.work`): `//` comments and `require ( ... )` blocks, which the Go grammar reads as it can.
    override val fileNames: List<String> get() = listOf("go.mod", "go.work")
    override val quotes: String get() = "\"'`"
    override val indent: String get() = "\t"
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*//\\s*#?region\\b") to Regex("^\\s*//\\s*#?endregion\\b"))

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** Go's module: its language and grammar. */
object GoModule : LanguageModule(GoLanguage) {
    override val grammars: List<String> get() = listOf("go")
}
