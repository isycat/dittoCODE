package ditto.ide.code

import ditto.ide.code.languages.DelimitedLanguage
import ditto.ide.code.languages.JsonLanguage
import ditto.ide.code.languages.KotlinLanguage
import ditto.ide.code.languages.MarkdownLanguage
import ditto.ide.code.languages.RustLanguage
import ditto.ide.code.languages.SlangLanguage
import ditto.ide.code.languages.TomlLanguage
import ditto.ide.code.languages.YamlLanguage

/**
 * A language the code editor knows: how it reads and colours it ([lexer]), how a line comments out, which brackets pair
 * and close as they are typed, and what it is called and its files end in. [id] names it, as VS Code names its
 * languages (`kotlin`, `rust`), so its grammars and settings find it.
 */
abstract class Language(
    val id: String,
    val displayName: String,
    vararg extensions: String,
) {
    /** Its files' extensions, lowercase, without the dot. */
    val extensions: List<String> = extensions.toList()

    /** A new lexer for one text. */
    abstract fun lexer(): Lexer

    /**
     * [lexer], where it can be had without holding the interface; null while what it reads through is made ready off the
     * interface's thread, as a TextMate grammar is.
     */
    open fun readyLexer(): Lexer? = lexer()

    /** What begins a comment running to the line's end, as `//`; null where there is none. */
    open val lineComment: String? = "//"

    /** What opens and closes a block comment, as `/*` and `*/`; null where there is none. */
    open val blockComment: Pair<String, String>? = "/*" to "*/"

    /** The brackets that pair, opening then closing, matched under the caret and closed as the opening one is typed. */
    open val brackets: String = "()[]{}"

    /** The characters that, typed over a selection, set a pair of themselves round it, besides the brackets and quotes. */
    open val surrounds: String = ""

    /** The quotes closed as the first is typed. */
    open val quotes: String = "\"'"

    /** Whether a new line after [before], the line's text up to the caret, steps in one indent further. */
    open fun indentsAfter(before: String): Boolean = before.trimEnd().lastOrNull()?.let { it == '{' || it == '(' || it == '[' } == true

    /** The spaces one indent is. */
    open val indent: String = "    "

    /** Whether its long lines wrap at the view's width unless asked otherwise, as VS Code wraps Markdown by default. */
    open val wraps: Boolean = false

    /** How its fold regions are found; null where it has none. */
    open val folding: FoldingProvider? = null

    /** How its structure view reads a file's outline; null where it has none. */
    open val structure: ditto.ide.structure.StructureProvider? = null

    /** A lexer that reads the whole of [buffer] at once, where the language colours that way outside VS Code themes; null for a line lexer. */
    open fun documentLexer(buffer: TextBuffer): Lexer? = null

    override fun toString(): String = displayName

    companion object {
        /** Plain text: nothing coloured. */
        val PLAIN: Language = object : Language("plaintext", "Plain text", "txt") {
            override fun lexer(): Lexer = PlainLexer
            override val lineComment: String? = null
            override val blockComment: Pair<String, String>? = null
            override val quotes: String = ""
        }

        /** Every language the code editor knows, plain text last. */
        val all: List<Language> by lazy { listOf(SlangLanguage, KotlinLanguage, RustLanguage, JsonLanguage, YamlLanguage, TomlLanguage, MarkdownLanguage, DelimitedLanguage.CSV, DelimitedLanguage.TSV, PLAIN) }

        /** The language a file named [name] is written in, by its extension; plain text for one none knows. */
        fun forFile(name: String): Language {
            val extension = name.substringAfterLast('/').substringAfterLast('\\').substringAfterLast('.', "").lowercase()
            return all.firstOrNull { extension in it.extensions } ?: PLAIN
        }
    }
}

/** Reads text as nothing but text. */
object PlainLexer : Lexer {
    override val start: Any = 0
    // Keeps nothing but its locals: a long line may be read on a thread of its own.
    override val concurrent: Boolean get() = true
    override fun line(line: String, state: Any, out: LineTokens): Any = state
}
