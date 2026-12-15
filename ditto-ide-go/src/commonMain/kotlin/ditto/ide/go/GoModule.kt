package ditto.ide.go

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.code.CodeFormat
import ditto.ide.code.ProgramFormatter
import ditto.ide.code.findProgram
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
import kotlinx.coroutines.CoroutineScope
import toolkit.files.FilePath
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars

/**
 * Go, as VS Code's Go support knows it: `.go` files, coloured through its grammar, commented with `//` and `/* */`,
 * indented with tabs as gofmt writes it, folded by indentation and by `// region` markers.
 */
object GoLanguage : Language("go", "Go", "go") {
    override val quotes: String get() = "\"'`"
    override val indent: String get() = "\t"
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*//\\s*#?region\\b") to Regex("^\\s*//\\s*#?endregion\\b"))

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** `go.mod` and `go.work`: their own grammar (directives, versions, `=>`), as VS Code names them "Go Module", commented with `//`, indented with tabs. */
object GoModLanguage : Language("go.mod", "Go Module") {
    override val fileNames: List<String> get() = listOf("go.mod", "go.work")
    override val quotes: String get() = "\"`"
    override val indent: String get() = "\t"
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*//\\s*#?region\\b") to Regex("^\\s*//\\s*#?endregion\\b"))

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** gopls, Go's language server, as VS Code's Go extension starts it: found on the `PATH`; its module files have ids of their own. */
object Gopls : ServerKind {
    override val name = "gopls"
    override fun languageId(file: FilePath) = when (file.name) {
        "go.mod" -> "go.mod"
        "go.work" -> "go.work"
        else -> "go"
    }
    override fun command(root: FilePath): List<String>? = findProgram("gopls")?.let { listOf(it) }
}

private val gofmt = ProgramFormatter("gofmt", command = { _, _ -> listOf("gofmt") })

/** gofmt, Go's formatter, for Go files: a module file is no Go for it, and stays as it is. */
private object Gofmt : CodeFormat.Formatter by gofmt {
    private fun module(path: FilePath?) = path != null && !path.name.endsWith(".go")
    override fun format(text: String, path: FilePath?, indent: String) =
        if (module(path)) Result.success(text) else gofmt.format(text, path, indent)
    override suspend fun formatOffThread(text: String, path: FilePath?, indent: String) =
        if (module(path)) Result.success(text to emptyList()) else gofmt.formatOffThread(text, path, indent)
}

/** Go's module: its language and grammar, its analysis from gopls and its formatter gofmt. */
object GoModule : LanguageModule(GoLanguage, GoModLanguage) {
    override val grammars: List<String> get() = listOf("go", "gomod")

    private val SERVERS = LanguageServers(Gopls, "Go analysis")

    override fun formatter(language: Language): CodeFormat.Formatter = Gofmt

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)
}
