package ditto.ide.cpp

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
 * C++, as VS Code's C and C++ extension knows it: `.cpp`, `.cc`, `.cxx`, `.hpp`, `.hh`, `.hxx` and the rest of its
 * extensions, and `.h` (a header may be C or C++, and the C++ grammar reads C), coloured through its grammar,
 * commented with `//` and `/* */`, folded as clangd folds it ([ClangdFolding]: brackets, preprocessor branches,
 * comments, `#pragma region`).
 */
object CppLanguage : Language(
    "cpp", "C++",
    "cpp", "cppm", "cc", "ccm", "cxx", "cxxm", "c++", "c++m", "hpp", "hh", "hxx", "h++", "h", "ii", "ino", "inl", "ipp", "ixx", "mpp", "mxx", "tpp", "txx",
) {
    override val folding: ProviderFolding = ProviderFolding { ClangdFolding.lineFolds(it) }

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** clangd, the C and C++ language server, as VS Code's clangd extension starts it: found on the `PATH`; it finds `compile_commands.json` as a terminal's clangd does. */
object ClangdCpp : ServerKind {
    override val name = "clangd"
    override fun languageId(file: FilePath) = "cpp"
    override fun command(root: FilePath): List<String>? = findProgram("clangd")?.let { listOf(it) }
}

/** clang-format, told the file's path, so it reads the `.clang-format` its directories hold. */
private val clangFormat = ProgramFormatter("clang-format", command = { path, _ -> listOf("clang-format", "--assume-filename=" + (path?.text ?: "file.cpp")) })

/** C++'s module: its language and grammar, its analysis from clangd and its formatter clang-format. */
object CppModule : LanguageModule(CppLanguage) {
    override val grammars: List<String> get() = listOf("cpp")

    private val SERVERS = LanguageServers(ClangdCpp, "C++ analysis")

    override fun formatter(language: Language): CodeFormat.Formatter = clangFormat

    override fun analysis(document: CodeDocument, documents: CodeDocuments, scope: CoroutineScope, marks: DocumentMarks): DocumentAnalysis =
        ServerDocumentAnalysis(document, documents, scope, marks, SERVERS)
}
