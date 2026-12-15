package ditto.ide.makefile

import androidx.compose.ui.graphics.Color
import ditto.ide.LanguageModule
import ditto.ide.StructureNode
import ditto.ide.code.IndentFolding
import ditto.ide.code.Language
import ditto.ide.code.Lexer
import ditto.ide.code.Place
import ditto.ide.code.languages.KeyGrammars

/**
 * Makefiles, as VS Code's make extension knows them: by name (`Makefile`, `GNUmakefile`) and by extension (`.mk`,
 * `.mak`), coloured through its grammar, commented with `#`, indented with tabs (recipes must be), folded by
 * indentation.
 */
object MakefileLanguage : Language("makefile", "Makefile", "mk", "mak") {
    override val fileNames: List<String> get() = listOf("Makefile", "makefile", "GNUmakefile", "OCamlMakefile")
    override val lineComment: String get() = "#"
    override val blockComment: Pair<String, String>? get() = null
    override val indent: String get() = "\t"
    override val folding: IndentFolding = IndentFolding()

    override fun lexer(): Lexer = KeyGrammars.lexer(this)
    override fun readyLexer(): Lexer? = KeyGrammars.readyLexer(this)
}

/** Makefiles' module: their language and grammar, and their targets as File Structure lists them. */
object MakefileModule : LanguageModule(MakefileLanguage) {
    override val grammars: List<String> get() = listOf("make")
    override val outline: (String) -> List<StructureNode> get() = ::targets

    private val TARGET = "f" to Color(0xFFC59BFF)

    // A rule's line: its targets, then `:` or `::`, not an assignment (`:=`, `::=`, `:::=`); recipes start with a tab.
    private val RULE = Regex("""^([^\t#:=\s][^#:=]*?)\s*::?(?![:=])""")

    /**
     * The targets [text] makes, in order, as GNU make reads its rules: each name before a rule's colon, each its own
     * entry where a rule names several; special targets (`.PHONY`) and pattern rules (`%.o`) too, as they are rules.
     */
    fun targets(text: String): List<StructureNode> {
        val out = ArrayList<StructureNode>()
        var continued = false
        for ((line, content) in text.split('\n').withIndex()) {
            val was = continued
            continued = content.trimEnd('\r').endsWith('\\')
            if (was) continue
            val match = RULE.find(content) ?: continue
            // The names start the line (the rule's pattern is anchored there).
            val names = match.groupValues[1]
            if ("$(" in names || "\${" in names) continue
            var at = 0
            for (name in names.split(' ', '\t')) {
                if (name.isNotEmpty()) {
                    val start = content.indexOf(name, at)
                    out += StructureNode(name, null, TARGET.first, TARGET.second, Place(line, start), Place(line, start), Place(line, content.trimEnd('\r').length))
                    at = start + name.length
                }
            }
        }
        return out
    }
}
