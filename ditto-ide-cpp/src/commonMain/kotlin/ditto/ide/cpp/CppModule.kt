package ditto.ide.cpp

import ditto.ide.LanguageModule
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

/** C++'s module: its language and grammar. */
object CppModule : LanguageModule(CppLanguage) {
    override val grammars: List<String> get() = listOf("cpp")
}
