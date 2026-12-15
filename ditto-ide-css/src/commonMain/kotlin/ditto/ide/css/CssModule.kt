package ditto.ide.css

import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.code.CodeFormat
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.ProjectPrettier
import ditto.ide.code.findProgram
import ditto.ide.code.languages.KeyGrammars
import ditto.ide.lsp.LanguageServers
import ditto.ide.lsp.ServerKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import toolkit.files.FilePath

/**
 * CSS, as VS Code's css extension knows it: `.css`, coloured through its grammar, commented with `/* */`, indented
 * after an open `{`, folded by indentation and by `/* #region */` markers.
 */
object CssLanguage : Language("css", "CSS", "css") {
    override val lineComment: String? get() = null
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*/\\*\\s*#region\\b.*\\*/") to Regex("^\\s*/\\*\\s*#endregion\\b.*\\*/"))

    // VS Code's increaseIndentPattern: a `{` left open on the line.
    override fun indentsAfter(before: String): Boolean = INDENTS.containsMatchIn(before)
    private val INDENTS = Regex("\\{[^}]*$")

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** vscode-css-language-server (of vscode-langservers-extracted, VS Code's own CSS support as other editors reach it), found on the `PATH`. */
object CssLanguageServer : ServerKind {
    override val name = "vscode-css-language-server"
    override fun languageId(file: FilePath) = "css"
    override fun command(root: FilePath): List<String>? = findProgram(name)?.let { listOf(it, "--stdio") }

    // VS Code gives it its settings with their defaults; given none (JSON null) it fails on every check.
    override fun settings(section: String?): JsonElement = SETTINGS

    /** VS Code's defaults of the `css` settings it reads: checked, every lint at its default level. */
    val SETTINGS: JsonElement = buildJsonObject {
        put("validate", true)
        putJsonObject("lint") {}
    }
}

/** CSS's module: its language and grammar, its analysis from vscode-css-language-server, the project's prettier as its formatter. */
object CssModule : LanguageModule(CssLanguage) {
    override val grammars: List<String> get() = listOf("css")

    private val SERVERS = LanguageServers(CssLanguageServer, "CSS analysis")

    override fun formatter(language: Language): CodeFormat.Formatter = ProjectPrettier

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)
}
