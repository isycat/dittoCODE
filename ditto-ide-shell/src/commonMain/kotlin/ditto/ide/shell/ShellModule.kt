package ditto.ide.shell

import androidx.compose.ui.graphics.Color
import ditto.ide.LanguageModule
import ditto.ide.StructureNode
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.Place
import ditto.ide.code.languages.KeyGrammars

/**
 * Shell scripts, as VS Code's shellscript extension knows them: by extension (`.sh`, `.bash`, `.zsh`, `.ksh`, `.fish`
 * and the shells' start-up files) and by name (`PKGBUILD`, `.envrc`), coloured through its grammar, commented with `#`,
 * folded by indentation and by `#region` markers.
 */
object ShellLanguage : Language(
    "shellscript", "Shell Script",
    "sh", "bash", "bashrc", "bash_aliases", "bash_profile", "bash_login", "ebuild", "eclass", "profile", "bash_logout",
    "xprofile", "xsession", "xsessionrc", "zsh", "zshrc", "zprofile", "zlogin", "zlogout", "zshenv", "zsh-theme", "fish",
    "ksh", "csh", "cshrc", "tcshrc", "yashrc", "yash_profile",
) {
    override val fileNames: List<String> get() = listOf(
        "APKBUILD", "PKGBUILD", ".envrc", ".hushlogin", "zshrc", "zshenv", "zlogin", "zprofile", "zlogout",
        "bashrc_Apple_Terminal", "zshrc_Apple_Terminal",
    )
    override val lineComment: String get() = "#"
    override val blockComment: Pair<String, String>? get() = null
    override val quotes: String get() = "\"'`"
    override val folding: IndentFolding = IndentFolding(markers = Regex("^\\s*#\\s*#?region\\b") to Regex("^\\s*#\\s*#?endregion\\b.*"))

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** Shell scripts' module: their language and grammar, and their functions as File Structure lists them. */
object ShellModule : LanguageModule(ShellLanguage) {
    override val grammars: List<String> get() = listOf("shellscript")
    override val outline: (String) -> List<StructureNode> get() = ::functions

    private val FUNCTION = "f" to Color(0xFFC59BFF)

    // `name() {` or `name () {`, and `function name {` or `function name() {`, as bash and zsh declare a function.
    private val DECLARATION = Regex("""^\s*(?:function\s+([\w:.\-+@]+)\s*(?:\(\s*\))?|([\w:.\-+@]+)\s*\(\s*\))\s*(?:\{|\(|$|#)""")

    /** The functions [text] declares, in order, as bash and zsh read them; each at the line it is declared on. */
    fun functions(text: String): List<StructureNode> {
        val out = ArrayList<StructureNode>()
        for ((line, content) in text.split('\n').withIndex()) {
            val match = DECLARATION.find(content) ?: continue
            val group = if (match.groups[1] != null) 1 else 2
            val name = match.groupValues[group]
            val start = content.indexOf(name, match.range.first)
            out += StructureNode(name, null, FUNCTION.first, FUNCTION.second, Place(line, start), Place(line, start), Place(line, content.trimEnd('\r').length))
        }
        return out
    }
}
