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
 * One declaration of a file, for File Structure: its [name], what more it says ([detail]: a function's parameters and type,
 * a property's type), its [kind], where its name is ([at]), the code it spans ([start] to [end]) and the declarations in it.
 */
class KotlinOutlined(
    val name: String, val detail: String?, val kind: KotlinSymbolKind,
    val at: Place, val start: Place, val end: Place, val children: List<KotlinOutlined> = emptyList(),
)

/**
 * A completion's offer: [text] put in place of the typed word ([insert] where it differs, the caret [caretAt] characters
 * into it), its [kind], and a [detail] (a type, a signature or a package); [imports], the edits that import it, before the
 * word, where the file does not see it yet.
 */
class KotlinOffer(
    val text: String, val kind: KotlinSymbolKind, val detail: String, val insert: String = text, val caretAt: Int = insert.length,
    val imports: List<KotlinEdit> = emptyList(),
)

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

/** Whether an action fixes an error, fixes what an inspection found, or is an intention. */
enum class KotlinActionKind { ERROR_FIX, INSPECTION_FIX, INTENTION }

/** Text from [start] to just before [end] (of the analysed text) put as [text]. */
class KotlinEdit(val start: Int, val end: Int, val text: String)

/**
 * What an action does: its [edits], and where the caret goes after them ([caret], or null for the caret moved with the
 * edits).
 */
class KotlinChange(
    val edits: List<KotlinEdit>, val caret: Int? = null,
    /** Where the action began, in the analysed text, and where the text it made ends, in the text made: a caret anywhere but at [anchor] goes to [end] (null: the caret moves with the edits). */
    val anchor: Int? = null, val end: Int? = null,
)

/** What a [KotlinChange] makes of a text. */
object KotlinChanges {
    /** Applies [change] to [text]: the text it makes. */
    fun apply(text: String, change: KotlinChange): String {
        val out = StringBuilder(text)
        for (edit in change.edits.sortedByDescending { it.start }) out.setRange(edit.start, edit.end, edit.text)
        return out.toString()
    }

    /**
     * Where [caret] stands after [change], where the action does not put it: moved with the text, as a caret moves when
     * IntelliJ applies the action's changes (before what is put where it stands; inside what changes, where it was, as
     * far as the new text reaches).
     */
    fun caretAfter(text: String, change: KotlinChange, caret: Int): Int {
        change.caret?.let { return it }
        if (change.anchor != null && change.end != null) return if (caret == change.anchor) caret else change.end
        var at = caret
        for (edit in change.edits.sortedByDescending { it.start }) {
            // Only what differs moves the caret: the edit less what it keeps at its ends.
            val old = text.substring(edit.start, edit.end)
            var prefix = 0
            while (prefix < old.length && prefix < edit.text.length && old[prefix] == edit.text[prefix]) prefix++
            var suffix = 0
            while (suffix < old.length - prefix && suffix < edit.text.length - prefix && old[old.length - 1 - suffix] == edit.text[edit.text.length - 1 - suffix]) suffix++
            val start = edit.start + prefix
            val end = edit.end - suffix
            val inserted = edit.text.length - prefix - suffix
            at = when {
                at <= start -> at
                at >= end -> at + inserted - (end - start)
                else -> minOf(at, start + inserted)
            }
        }
        return at
    }
}

/**
 * An action offered at the caret: its [text] in the list and its [kind]; [id] names it to [KotlinAnalyses.change] until
 * the actions of its document are asked for again or the document is forgotten. Where it asks which of its own to take,
 * [choice] lists them.
 */
class KotlinAction(val id: Long, val text: String, val kind: KotlinActionKind, val choice: KotlinActionChoice? = null)

/** A list of actions to choose from, under [title], as IntelliJ's `chooseAction` lists them. */
class KotlinActionChoice(val title: String, val actions: List<KotlinAction>)
