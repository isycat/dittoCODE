package ditto.ide.html

import androidx.compose.ui.graphics.Color
import com.isycat.compose.ditto.DittoIcons
import com.isycat.editormodule.ui.DocumentMode
import com.isycat.editormodule.ui.DocumentModes
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.FileMark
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
import toolkit.text.loc
import toolkit.web.webViews

/**
 * HTML, as VS Code's html extension knows it: `.html`, `.htm`, `.xhtml` and the template kinds it reads as HTML,
 * coloured through its grammar (CSS and JavaScript inside it through theirs), commented with `<!-- -->`, indented after
 * an opening tag as its indentation rules say, folded by indentation and by `<!-- #region -->` markers.
 */
object HtmlLanguage : Language("html", "HTML", "html", "htm", "shtml", "xhtml", "xht", "mdoc", "jsp", "asp", "aspx", "jshtm", "volt", "ejs", "rhtml") {
    override val lineComment: String? get() = null
    override val blockComment: Pair<String, String> get() = "<!--" to "-->"
    override val brackets: String get() = "()[]{}"
    override val surrounds: String get() = ""
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*<!--\\s*#region\\b.*-->") to Regex("^\\s*<!--\\s*#endregion\\b.*-->"))

    // VS Code's increaseIndentPattern: an element left open on the line (not a void one, not closed on it), a comment left open, a `{` left open.
    private val INDENTS = Regex("<(?!\\?|(?:area|base|br|col|frame|hr|html|img|input|keygen|link|menuitem|meta|param|source|track|wbr)\\b|[^>]*/>)([-_.A-Za-z0-9]+)(?=\\s|>)\\b[^>]*>(?!.*</\\1>)|<!--(?!.*-->)|\\{[^}\"']*$")

    override fun indentsAfter(before: String): Boolean = INDENTS.containsMatchIn(before)

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/**
 * vscode-html-language-server (of vscode-langservers-extracted, VS Code's own HTML support as other editors reach it):
 * found on the `PATH`; CSS and JavaScript in the page are its to answer too, as in VS Code.
 */
object HtmlLanguageServer : ServerKind {
    override val name = "vscode-html-language-server"
    override fun languageId(file: FilePath) = "html"
    override fun command(root: FilePath): List<String>? = findProgram(name)?.let { listOf(it, "--stdio") }
    override val initializationOptions: JsonElement get() = buildJsonObject {
        put("provideFormatter", false)
        putJsonObject("embeddedLanguages") {
            put("css", true)
            put("javascript", true)
        }
    }

    // VS Code gives it its settings with their defaults; given none (JSON null), the page's style is not checked.
    override fun settings(section: String?): JsonElement = when (section) {
        "css" -> buildJsonObject {
            put("validate", true)
            putJsonObject("lint") {}
        }
        else -> buildJsonObject {}
    }
}

/** HTML's module: its language and grammar, its analysis from vscode-html-language-server, the project's prettier as its formatter, its pages drawn beside their source. */
object HtmlModule : LanguageModule(HtmlLanguage) {
    override val mark: FileMark get() = FileMark(DittoIcons.Html, Color(0xFFE88AC0))
    override val grammars: List<String> get() = listOf("html")

    private val SERVERS = LanguageServers(HtmlLanguageServer, "HTML analysis")

    /** The files that are a page as they stand; the others (`.jsp`, `.ejs`) are what a program makes one of. */
    private val PAGES = setOf("html", "htm", "shtml", "xhtml", "xht")

    // Its source as it opens: the web engine starts as the page is first asked for.
    override fun modes(document: CodeDocument): DocumentModes? =
        if (webViews && document.file.name.substringAfterLast('.').lowercase() in PAGES)
            DocumentModes(listOf(HtmlPreviewView(document)), DocumentMode.Source, sourceTip = "Edit the page as it is written".loc)
        else null

    override fun formatter(language: Language): CodeFormat.Formatter = ProjectPrettier

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)
}
