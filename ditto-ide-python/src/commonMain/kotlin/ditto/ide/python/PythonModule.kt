package ditto.ide.python

import androidx.compose.ui.graphics.Color
import ditto.ide.CodeDocument
import ditto.ide.CodeDocuments
import ditto.ide.CodeRunner
import ditto.ide.DocumentAnalysis
import ditto.ide.DocumentMarks
import ditto.ide.LanguageModule
import ditto.ide.ServerDocumentAnalysis
import ditto.ide.StructureNode
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.Place
import ditto.ide.code.languages.KeyGrammars
import ditto.ide.code.startsPrograms
import ditto.ide.lsp.LanguageServerClient
import ditto.ide.lsp.LanguageServers
import kotlinx.coroutines.CoroutineScope

/** Python, as VS Code's python extension knows it, coloured through its grammar, commented with `#`, folded by its indentation. */
object PythonLanguage : Language("python", "Python", "py", "rpy", "pyw", "cpy", "gyp", "gypi", "pyi", "ipy", "pyt") {
    override val fileNames: List<String> get() = listOf("SConstruct", "SConscript")
    override val lineComment: String get() = "#"
    override val blockComment: Pair<String, String>? get() = null
    override val folding: IndentFolding = IndentFolding(offSide = true, markers = Regex("^\\s*#\\s*region\\b") to Regex("^\\s*#\\s*endregion\\b"))

    private val OPENS = Regex("""^\s*(?:def|class|for|if|elif|else|while|try|with|finally|except|async|match|case)\b.*:\s*$""")

    // As VS Code's onEnterRules for it, and after an open bracket as everywhere.
    override fun indentsAfter(before: String): Boolean = OPENS.matches(before) || super.indentsAfter(before)

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** Python's module: its language and grammar, its functions and classes as File Structure lists them, its analysis from the server installed, and its runner. */
object PythonModule : LanguageModule(PythonLanguage) {
    override val grammars: List<String> get() = listOf("python")
    override val outline: (String) -> List<StructureNode> get() = ::declarations

    private val SERVERS = LanguageServers(PythonServer(null), "Python analysis") { root, _ -> LanguageServerClient(root, PythonServer(root)) }

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)

    // The machine's own Python: none in a browser.
    override fun runner(language: Language, name: String): CodeRunner? = if (startsPrograms) PythonRunner else null

    private val FUNCTION = "f" to Color(0xFFC59BFF)
    private val CLASS = "c" to Color(0xFF6FB7FF)
    private val DECLARATION = Regex("""^\s*(?:(class)|(?:async\s+)?def)\s+(\w+)""")

    private class Declared(val indent: Int, val kind: Pair<String, Color>, val name: String, val start: Place, val end: Place) {
        val inside = ArrayList<Declared>()
        fun node(): StructureNode = StructureNode(name, null, kind.first, kind.second, start, start, end, inside.map { it.node() })
    }

    /** The classes and functions [text] declares, in order, each at the line it is declared on, those declared in it inside. */
    fun declarations(text: String): List<StructureNode> {
        val out = ArrayList<Declared>()
        // The declarations a line stands in, by their indents.
        val around = ArrayList<Declared>()
        var quotes: String? = null
        for ((line, content) in text.split('\n').withIndex()) {
            val was = quotes
            quotes = openAfter(content, was)
            if (was != null) continue
            val match = DECLARATION.find(content) ?: continue
            val indent = content.indexOfFirst { !it.isWhitespace() }
            while (around.isNotEmpty() && around.last().indent >= indent) around.removeAt(around.lastIndex)
            val name = match.groupValues[2]
            val start = Place(line, match.value.length - name.length)
            val declared = Declared(indent, if (match.groups[1] != null) CLASS else FUNCTION, name, start, Place(line, content.trimEnd('\r').length))
            (around.lastOrNull()?.inside ?: out) += declared
            around += declared
        }
        return out.map { it.node() }
    }

    /** The triple quotes left open after [line], where [open] were before it. */
    private fun openAfter(line: String, open: String?): String? {
        var quotes = open
        var at = 0
        while (at < line.length) {
            val now = quotes
            if (now != null) {
                val end = line.indexOf(now, at)
                if (end < 0) return now
                quotes = null
                at = end + 3
            } else when {
                line[at] == '#' -> return null
                line.startsWith("\"\"\"", at) || line.startsWith("'''", at) -> { quotes = line.substring(at, at + 3); at += 3 }
                line[at] == '"' || line[at] == '\'' -> {
                    val quote = line[at++]
                    while (at < line.length && line[at] != quote) at += if (line[at] == '\\') 2 else 1
                    at++
                }
                else -> at++
            }
        }
        return quotes
    }
}
