package ditto.ide.code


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
    open val extensions: List<String> = extensions.toList()

    /** Whole names its files go by whatever their extension, as `Makefile`; matched before any extension, as VS Code matches its `filenames`. */
    open val fileNames: List<String> get() = emptyList()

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

    /** What it does itself with Enter, Tab and Shift+Tab, and with pasted text, before the editor's own; null for nothing. */
    open val editing: LanguageEditing? = null

    /** Where its text is prose to check for spelling, where that is not its comments and strings; null for those. */
    open val prose: ProseRegions? = null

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

        /** Every language the code editor knows, its modules' ([ditto.ide.LanguageModule]), plain text last. */
        val all: List<Language> by lazy { ditto.ide.LanguageModule.all.flatMap { it.languages } + PLAIN }

        /** The language a file named [name] is written in, by its whole name, then its extension; plain text for one none knows. */
        fun forFile(name: String): Language {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
            all.firstOrNull { base in it.fileNames }?.let { return it }
            val extension = base.substringAfterLast('.', "").lowercase()
            return all.firstOrNull { extension in it.extensions } ?: PLAIN
        }
    }
}

/** What a language does itself as text is typed or pasted ([Language.editing]): each whether it took the key. */
interface LanguageEditing {
    /** Enter, with one caret and nothing selected. */
    fun newLine(editor: CodeEditor): Boolean = false

    /** Tab. */
    fun indent(editor: CodeEditor): Boolean = false

    /** Shift+Tab. */
    fun outdent(editor: CodeEditor): Boolean = false

    /** What goes in for [text] pasted over [selected] with one caret; null for [text] itself. */
    fun pasted(selected: String, text: String): String? = null

    /** What goes in for an [image] pasted from the clipboard over [selected] into [file] (null where it has none); null where the language ignores images. */
    fun pastedImage(selected: String, image: ClipboardImage, file: toolkit.files.FilePath?): String? = null
}

/** Where a language's text is prose ([Language.prose]). */
interface ProseRegions {
    /** The prose of [text], as offsets of it, in order; [state] is what [stateAt] says holds where [text] starts, null at a text's start. */
    fun of(text: String, state: String?): List<IntRange>

    /** What holds at the start of [line] of [lines] (an open code fence), for [of] on a piece of a text from there. */
    fun stateAt(lines: List<String>, line: Int): String?
}

/** Reads text as nothing but text. */
object PlainLexer : Lexer {
    override val start: Any = 0
    // Keeps nothing but its locals: a long line may be read on a thread of its own.
    override val concurrent: Boolean get() = true
    override fun line(line: String, state: Any, out: LineTokens): Any = state
}
