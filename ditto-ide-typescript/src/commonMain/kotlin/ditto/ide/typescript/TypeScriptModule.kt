package ditto.ide.typescript

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.code.CodeFormat
import ditto.ide.code.ProjectPrettier
import ditto.ide.code.findProgram
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
import kotlinx.coroutines.CoroutineScope
import toolkit.files.FilePath
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars

// As VS Code folds a language with no folding of its own: by indentation, and by `// region` markers.
private fun scriptFolding() = IndentFolding(markers = Regex("^\\s*//\\s*#?region\\b") to Regex("^\\s*//\\s*#?endregion\\b"))

/**
 * A language of VS Code's TypeScript and JavaScript support, coloured through its grammar, commented with `//` and
 * `/* */`, quoting with `"`, `'` and the backtick, folded by indentation and by `// region` markers.
 */
sealed class ScriptLanguage(id: String, name: String, vararg extensions: String) : Language(id, name, *extensions) {
    override val quotes: String get() = "\"'`"
    override val folding: IndentFolding = scriptFolding()

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** TypeScript: `.ts`, `.cts` and `.mts`. */
object TypeScriptLanguage : ScriptLanguage("typescript", "TypeScript", "ts", "cts", "mts")

/** TypeScript with JSX: `.tsx`. */
object TypeScriptReactLanguage : ScriptLanguage("typescriptreact", "TypeScript JSX", "tsx")

/** JavaScript: `.js`, `.mjs`, `.cjs`, `.es6` and `.pac`, and `jakefile`. */
object JavaScriptLanguage : ScriptLanguage("javascript", "JavaScript", "js", "es6", "mjs", "cjs", "pac") {
    override val fileNames: List<String> get() = listOf("jakefile")
}

/** JavaScript with JSX: `.jsx`. */
object JavaScriptReactLanguage : ScriptLanguage("javascriptreact", "JavaScript JSX", "jsx")

/** typescript-language-server, as VS Code's TypeScript support is reached by other editors: found on the `PATH`, with the file's own language id. */
object TypeScriptLanguageServer : ServerKind {
    override val name = "typescript-language-server"
    override fun languageId(file: FilePath) = when (file.name.substringAfterLast('.').lowercase()) {
        "ts", "cts", "mts" -> "typescript"
        "tsx" -> "typescriptreact"
        "jsx" -> "javascriptreact"
        else -> "javascript"
    }
    // It runs the TypeScript the project has (`node_modules/typescript`, as every TypeScript project with a build has it); where there is none it says so itself.
    override fun command(root: FilePath): List<String>? = findProgram("typescript-language-server")?.let { listOf(it, "--stdio") }
}

/** TypeScript's and JavaScript's module: their languages and grammars, their analysis from typescript-language-server and the project's prettier. */
object TypeScriptModule : LanguageModule(TypeScriptLanguage, TypeScriptReactLanguage, JavaScriptLanguage, JavaScriptReactLanguage) {
    override val grammars: List<String> get() = listOf("typescript", "javascript")

    private val SERVERS = LanguageServers(TypeScriptLanguageServer, "TypeScript analysis")

    override fun formatter(language: Language): CodeFormat.Formatter = ProjectPrettier

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)
}
