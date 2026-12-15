// Ported from Visual Studio Code 1.144 (indentRangeProvider), MIT, Copyright (c) 2015 - present Microsoft Corporation.
// Notices: ditto/ide/licenses/THIRD-PARTY.txt.
package ditto.ide.code

/**
 * Fold regions by indentation, as VS Code folds a language with no folding of its own (its `indentRangeProvider`, read
 * from VS Code 1.144): a line folds the lines after it that are indented further, up to the last of them; blank lines
 * count with the region below them, or, for an [offSide] language (one whose blocks end where the indentation does, as
 * Python's), with the region above. [markers], a language's `folding.markers` (as `#region` and `#endregion`), fold
 * from a start marker to its end marker whatever the indentation. The regions go through [ProviderFolding], as VS
 * Code's limit takes them.
 */
class IndentFolding(
    private val offSide: Boolean = false,
    private val markers: Pair<Regex, Regex>? = null,
    private val tabSize: Int = 4,
) : FoldingProvider {
    private val pattern = markers?.let { (start, end) -> Regex("(${start.pattern})|(?:${end.pattern})") }

    private val folding = ProviderFolding { text -> lines(text) }

    override fun regions(text: CharSequence): List<FoldRegion> = folding.regions(text)

    private class Previous(var indent: Int, var endAbove: Int, var line: Int)

    /** The regions, as first and last lines counted from 0, one after another. */
    private fun lines(text: String): IntArray {
        val lines = text.split('\n')
        val count = lines.size
        val found = ArrayList<Int>()
        val previous = ArrayList<Previous>()
        previous += Previous(-1, count + 1, count + 1)
        // Lines counted from 1, as VS Code counts them, read from the last up.
        for (line in count downTo 1) {
            val content = lines[line - 1].removeSuffix("\r")
            val indent = indentOf(content)
            var top = previous.last()
            if (indent == -1) {
                if (offSide) top.endAbove = line
                continue
            }
            val match = pattern?.find(content)
            if (match != null) {
                if (match.groups[1] != null) {
                    // A start marker: the regions inside it go, and it folds to its end marker.
                    var i = previous.size - 1
                    while (i > 0 && previous[i].indent != -2) i--
                    if (i > 0) {
                        while (previous.size > i + 1) previous.removeAt(previous.size - 1)
                        top = previous[i]
                        found += line; found += top.line
                        top.line = line
                        top.indent = indent
                        top.endAbove = line
                        continue
                    }
                    // No end marker below it: an ordinary line.
                } else {
                    previous += Previous(-2, line, line)
                    continue
                }
            }
            if (top.indent > indent) {
                do {
                    previous.removeAt(previous.size - 1)
                    top = previous.last()
                } while (top.indent > indent)
                val end = top.endAbove - 1
                if (end - line >= 1) { found += line; found += end }
            }
            if (top.indent == indent) top.endAbove = line
            else previous += Previous(indent, line, line)
        }
        // VS Code's lines from 1 to ProviderFolding's from 0.
        return IntArray(found.size) { found[it] - 1 }
    }

    /** The columns [line]'s indentation takes, tabs to the next stop; -1 for a line of nothing but spaces. */
    private fun indentOf(line: String): Int {
        var indent = 0
        for (c in line) {
            when (c) {
                ' ' -> indent++
                '\t' -> indent = indent - indent % tabSize + tabSize
                else -> return indent
            }
        }
        return -1
    }
}
