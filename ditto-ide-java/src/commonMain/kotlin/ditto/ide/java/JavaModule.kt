package ditto.ide.java

import ditto.ide.LanguageModule
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.languages.KeyGrammars

/**
 * Java, as VS Code's Java support knows it: `.java` files, coloured through its grammar, commented with `//` and
 * `/* */`, folded by indentation and by `// region` and `// <editor-fold>` markers.
 */
object JavaLanguage : Language("java", "Java", "java", "jav") {
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*//\\s*(?:(?:#?region\\b)|(?:<editor-fold\\b))") to Regex("^\\s*//\\s*(?:(?:#?endregion\\b)|(?:</editor-fold>))"))

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** Java's module: its language and grammar. */
object JavaModule : LanguageModule(JavaLanguage) {
    override val grammars: List<String> get() = listOf("java")
}
