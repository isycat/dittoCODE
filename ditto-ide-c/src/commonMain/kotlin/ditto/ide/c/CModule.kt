package ditto.ide.c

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
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.ProviderFolding
import ditto.ide.code.languages.ClangdFolding
import ditto.ide.code.languages.KeyGrammars

/**
 * C, as VS Code's C and C++ extension knows it: `.c` and `.i` files, coloured through its grammar, commented with `//`
 * and `/* */`, folded as clangd folds it ([ClangdFolding]: brackets, preprocessor branches, comments, `#pragma region`).
 * A `.h` file is C++'s, as VS Code reads it: a header may be either, and C++'s grammar reads C.
 */
object CLanguage : Language("c", "C", "c", "i") {
    override val folding: ProviderFolding = ProviderFolding { ClangdFolding.lineFolds(it) }

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** clangd, the C and C++ language server, as VS Code's clangd extension starts it: found on the `PATH`; it finds `compile_commands.json` as a terminal's clangd does. */
object ClangdC : ServerKind {
    override val name = "clangd"
    override fun languageId(file: FilePath) = "c"
    override fun command(root: FilePath): List<String>? = findProgram("clangd")?.let { listOf(it) }
}

/** clang-format, told the file's path, so it reads the `.clang-format` its directories hold. */
private val clangFormat = ProgramFormatter("clang-format", command = { path, _ -> listOf("clang-format", "--assume-filename=" + (path?.text ?: "file.c")) })

/** C's module: its language and grammar, its analysis from clangd and its formatter clang-format. */
object CModule : LanguageModule(CLanguage) {
    override val grammars: List<String> get() = listOf("c")

    private val SERVERS = LanguageServers(ClangdC, "C analysis")

    override fun formatter(language: Language): CodeFormat.Formatter = clangFormat

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)
}
