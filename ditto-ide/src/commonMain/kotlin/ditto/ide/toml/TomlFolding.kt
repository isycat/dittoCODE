package ditto.ide.toml

import ditto.ide.code.FoldRegion
import ditto.ide.code.FoldingProvider
import ditto.ide.code.search
import ditto.ide.code.lineStarts

/**
 * TOML's fold regions as IntelliJ IDEA's TOML plugin finds them (`TomlFoldingBuilder`): a table's or an array of
 * tables' pairs, from its header's end to its last pair's end (`{...}`), and each array (`[...]`) and inline table
 * (`{...}`) with something in it; besides, `# region` / `# endregion` comments, as IntelliJ's custom regions, and a
 * run of whole-line comments (`#...`). Only what spans lines folds, as VS Code folds.
 */
object TomlFolding : FoldingProvider {
    override fun regions(text: CharSequence): List<FoldRegion> {
        // Read where it lies: a LinesText stops the pass once the text changes again.
        val string = text
        val syntax = TomlSyntax.read(string)
        val starts = lineStarts(string)
        fun lineOf(offset: Int): Int = starts.search(offset).let { if (it >= 0) it else -it - 2 }
        val out = ArrayList<FoldRegion>()
        fun fold(start: Int, end: Int, placeholder: String) {
            if (end > start && lineOf(start) < lineOf(end)) out += FoldRegion(start, end, placeholder)
        }
        fun value(value: TomlSyntax.Value) {
            when (value) {
                is TomlSyntax.ArrayValue -> if (value.items.isNotEmpty()) {
                    fold(value.start, value.end, "[...]")
                    value.items.forEach(::value)
                }
                is TomlSyntax.InlineTable -> if (value.pairs.isNotEmpty()) {
                    fold(value.start, value.end, "{...}")
                    value.pairs.forEach { value(it.value) }
                }
                else -> {}
            }
        }
        var header: TomlSyntax.Header? = null
        var last: TomlSyntax.Pair? = null
        fun closeTable() {
            val h = header ?: return
            last?.let { fold(h.end, it.end, "{...}") }
        }
        for (statement in syntax.statements) {
            when (statement) {
                is TomlSyntax.Header -> { closeTable(); header = statement; last = null }
                is TomlSyntax.Pair -> { last = statement; value(statement.value) }
                is TomlSyntax.BrokenHeader -> { closeTable(); header = null; last = null }
            }
        }
        closeTable()
        comments(string, syntax.comments, starts, ::lineOf, ::fold)
        return out.sortedBy { it.start }
    }

    private fun comments(text: CharSequence, comments: List<TomlSyntax.Comment>, starts: IntArray, lineOf: (Int) -> Int, fold: (Int, Int, String) -> Unit) {
        val regions = ArrayList<TomlSyntax.Comment>()
        var runStart: TomlSyntax.Comment? = null
        var runEnd: TomlSyntax.Comment? = null
        fun endRun() {
            val first = runStart ?: return
            val end = runEnd!!
            if (first !== end) fold(first.end, end.end, "#...")
            runStart = null
        }
        for (comment in comments) {
            val body = text.substring(comment.start + 1, comment.end).trim()
            when {
                REGION.matches(body) -> { endRun(); regions += comment; continue }
                END_REGION.matches(body) -> {
                    endRun()
                    regions.removeLastOrNull()?.let { open ->
                        val name = text.substring(open.start + 1, open.end).trim().substringAfter("region").trim()
                        fold(open.start, comment.end, name.ifEmpty { "..." })
                    }
                    continue
                }
            }
            val line = lineOf(comment.start)
            val alone = text.substring(starts[line], comment.start).isBlank()
            val previous = runEnd
            if (alone && runStart != null && previous != null && lineOf(previous.start) == line - 1) runEnd = comment
            else {
                endRun()
                if (alone) { runStart = comment; runEnd = comment }
            }
        }
        endRun()
    }

    private val REGION = Regex("""region\b.*""")
    private val END_REGION = Regex("""endregion\b.*""")
}
