package ditto.ide.code.languages

import ditto.ide.code.Language
import ditto.ide.code.Lexer

/**
 * Rust, coloured through its TextMate grammar: under a VS Code theme as VS Code colours it, and under a JetBrains scheme
 * as IntelliJ IDEA colours Rust without a Rust plugin, through the same grammar and its TextMate rules.
 */
object RustLanguage : Language("rust", "Rust", "rs") {
    /** As rust-analyzer folds it in VS Code: its own folding over its own parser, folded whole lines as VS Code folds them. */
    override val folding: ditto.ide.code.FoldingProvider? get() = ditto.ide.code.rust.rustFolding

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}
