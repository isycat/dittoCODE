package ditto.ide.markdown

import ditto.ide.code.FoldingProvider
import ditto.ide.code.Language
import ditto.ide.code.LanguageEditing
import ditto.ide.code.Lexer
import ditto.ide.code.ProseRegions
import ditto.ide.code.TextBuffer
import ditto.ide.code.languages.KeyGrammars
import ditto.ide.markdown.intellij.IntelliJMarkdownFolding
import ditto.ide.markdown.intellij.IntelliJMarkdownLexer

/**
 * Markdown, as documentation and notes are written: under a VS Code theme coloured through its TextMate grammar, as VS
 * Code colours it; otherwise as IntelliJ IDEA's Markdown plugin colours it (IntelliJMarkdownLexer).
 */
object MarkdownLanguage : Language("markdown", "Markdown", "md", "markdown") {
    /** As IntelliJ IDEA's Markdown plugin folds it. */
    override val folding: FoldingProvider = IntelliJMarkdownFolding
    override fun documentLexer(buffer: TextBuffer): Lexer = IntelliJMarkdownLexer(buffer)
    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
    override val lineComment: String? = null
    override val blockComment: Pair<String, String> = "<!--" to "-->"
    override val brackets: String = "()[]{}"
    override val quotes: String = "`"
    override val surrounds: String = "*_~`\"'"
    override fun indentsAfter(before: String): Boolean = false
    override val wraps: Boolean = true
    override val editing: LanguageEditing get() = MarkdownEditing
    override val prose: ProseRegions get() = MarkdownProse
}
