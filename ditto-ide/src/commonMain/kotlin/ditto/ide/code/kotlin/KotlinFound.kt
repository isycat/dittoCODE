package ditto.ide.code.kotlin

import ditto.ide.code.HighlightKey
import ditto.ide.code.LineTokens
import ditto.ide.code.Place

/** A use of what the name at the caret stands for, from [start] to just before [end], and whether it writes. */
class KotlinOccurrence(val start: Int, val end: Int, val write: Boolean)

/** The uses at the caret as an editor marks them, in IntelliJ's keys. */
object KotlinOccurrenceMarks {
    /** IntelliJ's keys for the element under the caret, read and written. */
    val READ = HighlightKey.of("IDENTIFIER_UNDER_CARET_ATTRIBUTES")
    val WRITE = HighlightKey.of("WRITE_IDENTIFIER_UNDER_CARET_ATTRIBUTES")

    fun keyOf(use: KotlinOccurrence) = if (use.write) WRITE else READ

    /** [found] in [text] as marks by line ([ditto.ide.code.Highlighter.overlay]'s): columns of each line, in IntelliJ's keys. */
    fun byLine(text: String, found: List<KotlinOccurrence>): Map<Int, IntArray> {
        if (found.isEmpty()) return emptyMap()
        val starts = ArrayList<Int>()
        starts += 0
        for (i in text.indices) if (text[i] == '\n') starts += i + 1
        return byLine(found) { offset ->
            val index = starts.binarySearch(offset)
            val line = if (index >= 0) index else -index - 2
            Place(line, offset - starts[line])
        }
    }

    /**
     * [found] as marks by line, each offset's line and column given by [placeOf]: an exit that spans lines (a `return`
     * of a call written over several) is marked on each, from its start to the line's end, then from each line's start.
     */
    fun byLine(found: List<KotlinOccurrence>, placeOf: (Int) -> Place): Map<Int, IntArray> {
        if (found.isEmpty()) return emptyMap()
        val out = HashMap<Int, LineTokens>()
        for (use in found) {
            val start = placeOf(use.start)
            val end = placeOf(use.end)
            for (line in start.line..end.line) {
                val from = if (line == start.line) start.column else 0
                val to = if (line == end.line) end.column else Int.MAX_VALUE / 2
                if (to > from) out.getOrPut(line) { LineTokens() }.add(from, to, keyOf(use))
            }
        }
        return out.mapValues { it.value.toArray() }
    }
}

/**
 * A declaration whose uses IntelliJ's code vision counts above it: where it begins ([start], its annotations and
 * modifiers, after its documentation), where its name does ([name]), and how many uses it has across the module
 * ([count]), as Find Usages of it alone lists them.
 */
class KotlinUsageCount(val start: Int, val name: Int, val count: Int)

/** What a declaration or a completion's offer is. */
enum class KotlinSymbolKind { LOCAL, PARAMETER, PROPERTY, FUNCTION, CLASS, INTERFACE, OBJECT, ENUM, ENUM_ENTRY, TYPE_ALIAS, KEYWORD }

/**
 * A completion's offer: [text] put in place of the typed word ([insert] where it differs, the caret [caretAt] characters
 * into it), its [kind], and a [detail] (a type, a signature or a package).
 */
class KotlinOffer(val text: String, val kind: KotlinSymbolKind, val detail: String, val insert: String = text, val caretAt: Int = insert.length)

/** A place in a file: its path and an offset in its text. */
class KotlinLocation(val file: String, val offset: Int)

/**
 * The uses of [name] across a module: each file's ranges in [byFile], those that are its declaration's own name in
 * [declared] (their starts), and [texts], the files' texts the ranges are in. Files by their paths.
 */
class KotlinUses(
    val name: String,
    val byFile: Map<String, List<IntRange>>,
    val declared: Map<String, Set<Int>> = emptyMap(),
    val texts: Map<String, String> = emptyMap(),
)
