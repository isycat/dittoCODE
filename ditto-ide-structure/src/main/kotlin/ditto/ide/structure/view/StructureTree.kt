package ditto.ide.structure.view

import ditto.ide.structure.StructureNode
import ditto.ide.structure.StructureProblem

/** How a level of the outline is ordered: as written (VS Code's Position), by name, or by kind then name (Category). */
enum class StructureSort { POSITION, NAME, KIND }

/**
 * Which nodes are open: those above [depth] unless toggled, those at or below it only where toggled. A node is named by
 * its [StructureRow.path], so a node keeps its state while the text round it changes.
 */
data class Expansion(val depth: Int = OPENED_DEPTH, val toggled: Set<String> = emptySet()) {
    fun isOpen(path: String, level: Int): Boolean = (level < depth) != (path in toggled)

    fun toggle(path: String): Expansion = copy(toggled = if (path in toggled) toggled - path else toggled + path)

    fun open(path: String, level: Int): Expansion = if (isOpen(path, level)) this else toggle(path)

    fun close(path: String, level: Int): Expansion = if (isOpen(path, level)) toggle(path) else this

    companion object {
        /** The top level open as a file's outline first shows, its members in sight, as IntelliJ's structure view opens. */
        const val OPENED_DEPTH = 1
        val ALL = Expansion(Int.MAX_VALUE)
        val NONE = Expansion(0)
    }
}

/**
 * One row the panel draws: its [node], [level] of nesting, [path] (its names from the top, a repeated name numbered
 * among its siblings), whether it has rows inside and is [open], the letters of its name the filter matched, and the
 * errors and warnings within its range.
 */
class StructureRow(
    val node: StructureNode,
    val level: Int,
    val path: String,
    val parent: String?,
    val hasChildren: Boolean,
    val open: Boolean,
    val matched: IntArray,
    val errors: Int,
    val warnings: Int,
)

/** The outline's rows, its nodes [sorted], those the [filter] keeps, opened as [expansion] says; problems counted per node. */
object StructureTree {
    fun rows(
        nodes: List<StructureNode>,
        expansion: Expansion,
        sort: StructureSort = StructureSort.POSITION,
        filter: String = "",
        problems: List<StructureProblem> = emptyList(),
    ): List<StructureRow> {
        val out = ArrayList<StructureRow>()
        val query = filter.trim()
        val counts = counts(nodes, problems)
        // Whether a node or one inside it matches: what a filter keeps, with the nodes above it.
        fun kept(node: StructureNode): Boolean = query.isEmpty() || match(node.name, query) != null || node.children.any { kept(it) }

        fun walk(level: List<StructureNode>, depth: Int, parent: String?) {
            val paths = paths(level, parent)
            for (node in sorted(level, sort)) {
                val path = paths.getValue(node)
                if (!kept(node)) continue
                val children = if (query.isEmpty()) node.children else node.children.filter { kept(it) }
                // While filtering, every node with a match below it shows open, as VS Code's filter shows its matches.
                val open = children.isNotEmpty() && (query.isNotEmpty() || expansion.isOpen(path, depth))
                val (errors, warnings) = counts[node] ?: NONE
                out += StructureRow(node, depth, path, parent, children.isNotEmpty(), open, if (query.isEmpty()) NO_MATCH else match(node.name, query) ?: NO_MATCH, errors, warnings)
                if (open) walk(children, depth + 1, path)
            }
        }
        walk(nodes, 0, null)
        return out
    }

    /**
     * The errors and warnings each node holds: each problem counted on the deepest node round its start and on every
     * node above that one, so a table defined in pieces counts only its own.
     */
    private fun counts(nodes: List<StructureNode>, problems: List<StructureProblem>): Map<StructureNode, Pair<Int, Int>> {
        if (problems.isEmpty()) return emptyMap()
        val out = java.util.IdentityHashMap<StructureNode, Pair<Int, Int>>()
        for (problem in problems) {
            var level = nodes
            while (true) {
                val node = level.lastOrNull { problem.start >= it.start && problem.start < maxOf(it.end, it.start + 1) } ?: break
                val (errors, warnings) = out[node] ?: NONE
                out[node] = if (problem.error) errors + 1 to warnings else errors to warnings + 1
                level = node.children
            }
        }
        return out
    }

    /** Each node of a level by its path under [parent]: its name, a name repeated numbered in the text's order, whatever the sort. */
    private fun paths(level: List<StructureNode>, parent: String?): Map<StructureNode, String> {
        val seen = HashMap<String, Int>()
        val out = java.util.IdentityHashMap<StructureNode, String>()
        for (node in level) {
            val n = seen.merge(node.name, 1, Int::plus)!!
            // Each name with its length before it, so no name, whatever it holds, reads as two.
            out[node] = (parent ?: "") + node.name.length + ":" + node.name + "#" + n + "/"
        }
        return out
    }

    /** A level's nodes in [sort]'s order; the sort is stable, so equal names keep the text's order. */
    fun sorted(level: List<StructureNode>, sort: StructureSort): List<StructureNode> = when (sort) {
        StructureSort.POSITION -> level
        StructureSort.NAME -> level.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        StructureSort.KIND -> level.sortedWith(compareBy<StructureNode> { it.kind.ordinal }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }

    /**
     * The path of the deepest node whose range holds [offset] (its start up to its end), as the panel follows the caret;
     * null where none does. Nodes are searched inside one another whatever their parents' ranges.
     */
    fun pathAt(nodes: List<StructureNode>, offset: Int): List<String>? {
        var best: List<String>? = null
        fun walk(level: List<StructureNode>, above: List<String>) {
            val paths = paths(level, above.lastOrNull())
            for (node in level) {
                val here = above + paths.getValue(node)
                if (offset >= node.start && offset <= node.end) best = here
                walk(node.children, here)
            }
        }
        walk(nodes, emptyList())
        return best
    }

    /**
     * The letters of [name] that [query] matches, as IntelliJ's speed search matches: its letters in order, ignoring
     * case, each starting a word (`gI` for `getItem`, `rC` for `readConfig`) or following the letter matched before
     * it; first as one run anywhere in the name. Null where it does not match.
     */
    fun match(name: String, query: String): IntArray? {
        if (query.isEmpty()) return NO_MATCH
        val at = name.indexOf(query, ignoreCase = true)
        if (at >= 0) return IntArray(query.length) { at + it }
        val out = IntArray(query.length)
        fun hump(i: Int) = i == 0 || name[i].isUpperCase() && !name[i - 1].isUpperCase() || !name[i - 1].isLetterOrDigit()
        // Where the rest of the query from a letter on, after a match ending at a place, was found not to match: each
        // tried once, so a long name costs its length times the query's.
        val failed = HashSet<Long>()
        fun from(q: Int, start: Int): Boolean {
            if (q == query.length) return true
            val key = q.toLong() shl 32 or start.toLong()
            if (key in failed) return false
            for (i in start until name.length) {
                if (!name[i].equals(query[q], ignoreCase = true)) continue
                if (!(hump(i) || q > 0 && out[q - 1] == i - 1)) continue
                out[q] = i
                if (from(q + 1, i + 1)) return true
            }
            failed += key
            return false
        }
        return if (from(0, 0)) out else null
    }

    private val NO_MATCH = IntArray(0)
    private val NONE = 0 to 0

}
