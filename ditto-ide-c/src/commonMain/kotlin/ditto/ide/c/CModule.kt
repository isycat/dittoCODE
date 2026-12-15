package ditto.ide.c

import ditto.ide.LanguageModule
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

/** C's module: its language and grammar. */
object CModule : LanguageModule(CLanguage) {
    override val grammars: List<String> get() = listOf("c")
}
