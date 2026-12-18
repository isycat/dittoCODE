package ditto.ide.code.languages


import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.PlainLexer
import ditto.ide.textmate.Grammars
import ditto.ide.textmate.TextMateKeyLexer
import ditto.ide.textmate.TextMateTheme
import ditto.ide.textmate.ReadyGrammars

/** The grammars languages without a lexer of their own read through, under a theme of kinds of text. */
object KeyGrammars {
    private val lock = SynchronizedObject()

    val registry by lazy { Grammars.installed.registry(TextMateTheme.create(emptyList())) }

    /** A lexer reading [language] through its TextMate grammar, coloured by kinds of text; plain where none is found. */
    fun lexer(language: Language): Lexer = synchronized(lock) { Grammars.installed.grammar(registry, language.id) }?.let(::TextMateKeyLexer) ?: PlainLexer

    private val warmed = ReadyGrammars { id -> synchronized(lock) { Grammars.installed.grammar(registry, id) } }

    /** [lexer] once [TextMateWarmup] has made the language ready; null until then, while it is. */
    fun readyLexer(language: Language): Lexer? = if (warmed.ready(language.id)) lexer(language) else null
}
