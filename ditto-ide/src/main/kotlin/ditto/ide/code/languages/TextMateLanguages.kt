package ditto.ide.code.languages

import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.PlainLexer
import ditto.ide.textmate.Grammars
import ditto.ide.textmate.TextMateKeyLexer
import ditto.ide.textmate.TextMateTheme
import ditto.ide.textmate.ReadyGrammars

/** The grammars languages without a lexer of their own read through, under a theme of kinds of text. */
internal object KeyGrammars {
    val registry by lazy { Grammars.installed.registry(TextMateTheme.create(emptyList())) }

    /** A lexer reading [language] through its TextMate grammar, coloured by kinds of text; plain where none is found. */
    fun lexer(language: Language): Lexer = synchronized(this) { Grammars.installed.grammar(registry, language.id) }?.let(::TextMateKeyLexer) ?: PlainLexer

    private val warmed = ReadyGrammars { id -> synchronized(this) { Grammars.installed.grammar(registry, id) } }

    /** [lexer] once [TextMateWarmup] has made the language ready; null until then, while it is. */
    fun readyLexer(language: Language): Lexer? = if (warmed.ready(language.id)) lexer(language) else null
}

/**
 * Rust, coloured through its TextMate grammar: under a VS Code theme as VS Code colours it, and under a JetBrains scheme
 * as IntelliJ IDEA colours Rust without a Rust plugin, through the same grammar and its TextMate rules.
 */
object RustLanguage : Language("rust", "Rust", "rs") {
    /** As rust-analyzer folds it in VS Code: its own folding over its own parser, folded whole lines as VS Code folds them. */
    // The native library loads as the first Rust file folds, not as the languages are listed, so one that cannot load
    // fails that folding alone, as folding says.
    override val folding: ditto.ide.code.FoldingProvider = ditto.ide.code.ProviderFolding { ditto.ide.code.rust.RustSyntax.lineFolds(it) }
    override val structure: ditto.ide.structure.StructureProvider get() = ditto.ide.structure.RustStructure

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/**
 * Markdown, as documentation and notes are written: under a VS Code theme coloured through its TextMate grammar, as VS
 * Code colours it; otherwise as IntelliJ IDEA's Markdown plugin colours it (IntelliJMarkdownLexer).
 */
object MarkdownLanguage : Language("markdown", "Markdown", "md", "markdown") {
    /** As IntelliJ IDEA's Markdown plugin folds it. */
    override val folding: ditto.ide.code.FoldingProvider = ditto.ide.markdown.intellij.IntelliJMarkdownFolding
    override val structure: ditto.ide.structure.StructureProvider get() = ditto.ide.structure.MarkdownStructure
    override fun documentLexer(buffer: ditto.ide.code.TextBuffer): Lexer = ditto.ide.markdown.intellij.IntelliJMarkdownLexer(buffer)
    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
    override val lineComment: String? = null
    override val blockComment: Pair<String, String> = "<!--" to "-->"
    override val brackets: String = "()[]{}"
    override val quotes: String = "`"
    override val surrounds: String = "*_~`\"'"
    override fun indentsAfter(before: String): Boolean = false
    override val wraps: Boolean = true
}
