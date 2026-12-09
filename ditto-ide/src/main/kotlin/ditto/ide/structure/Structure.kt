package ditto.ide.structure

import androidx.compose.ui.graphics.Color

/**
 * What a node of a file's structure is, in the order VS Code's Outline sorts by category (its `SymbolKind`), each with
 * the one-letter mark and tint the IDE's completion lists give the same kind.
 */
enum class StructureKind(val mark: String, val tint: Color) {
    FILE("F", Color(0xFFA3A7B3)),
    MODULE("m", Color(0xFF6FD0C5)),
    PACKAGE("p", Color(0xFF6FD0C5)),
    CLASS("C", Color(0xFF6FD0C5)),
    OBJECT("O", Color(0xFF6FD0C5)),
    INTERFACE("I", Color(0xFF6FD0C5)),
    ENUM("E", Color(0xFF6FD0C5)),
    STRUCT("S", Color(0xFF6FD0C5)),
    TRAIT("T", Color(0xFF6FD0C5)),
    IMPL("i", Color(0xFF6FD0C5)),
    TYPE_ALIAS("T", Color(0xFF6FD0C5)),
    CONSTRUCTOR("c", Color(0xFFC59BFF)),
    FUNCTION("f", Color(0xFFC59BFF)),
    MACRO("M", Color(0xFFC59BFF)),
    PROPERTY("p", Color(0xFFE8C46A)),
    FIELD("p", Color(0xFFE8C46A)),
    CONSTANT("c", Color(0xFFE8C46A)),
    VARIABLE("v", Color(0xFF8AB4FF)),
    ENUM_ENTRY("e", Color(0xFFF2B07A)),
    HEADING("H", Color(0xFF8AB4FF)),
    REGION("r", Color(0xFFA3A7B3)),
    TABLE("t", Color(0xFF6FD0C5)),
    KEY("k", Color(0xFFA3A7B3)),
    ARRAY("a", Color(0xFF6FD0C5)),
    STRING("s", Color(0xFF9ECE6A)),
    NUMBER("n", Color(0xFFE8C46A)),
    BOOLEAN("b", Color(0xFFF2B07A)),
    NULL("n", Color(0xFFA3A7B3)),
}

/** Who sees a declaration, where its language says (Kotlin's modifiers), as IntelliJ marks it on each node. */
enum class StructureVisibility { PUBLIC, INTERNAL, PROTECTED, PRIVATE }

/**
 * One node of a file's structure: its [name] and the [detail] shown muted after it (a signature, a value), its [kind],
 * the range of text it covers ([start] to [end]) and of its name ([nameStart] to [nameEnd]), where going to it puts the
 * caret, and the nodes inside it, in the text's order.
 */
class StructureNode(
    val name: String,
    val kind: StructureKind,
    val start: Int,
    val end: Int,
    val nameStart: Int = start,
    val nameEnd: Int = nameStart,
    val detail: String = "",
    val children: List<StructureNode> = emptyList(),
    /** Who sees it; null where its language does not say. */
    val visibility: StructureVisibility? = null,
)

/**
 * How a language reads a text's structure, as IntelliJ's structure view and VS Code's document symbols read it: from
 * the language's own parse, never from a server. [name] is the file's name, which tells a Kotlin script from a source
 * file. Called off the interface's thread; it never throws on text half typed.
 */
interface StructureProvider {
    fun structure(text: CharSequence, name: String): List<StructureNode>
}

/** A problem as its document marks it: its range, and whether it is an error (else a warning). */
class StructureProblem(val start: Int, val end: Int, val error: Boolean)

/**
 * A document whose structure a structure view shows, read as state: its language's [provider], its file's [name], its
 * text's [revision] (each edit changes it), its [caretOffset]. [textSnapshot] is taken on the interface's thread: its text
 * as it stands, for another thread to read, made without copying it. [goTo] puts the caret before a node's name and
 * shows it, giving the document the keyboard where [focus].
 */
interface StructuredText {
    val provider: StructureProvider?
    val name: String
    val revision: Long
    val caretOffset: Int
    fun textSnapshot(): CharSequence
    fun goTo(node: StructureNode, focus: Boolean)

    /** Its problems as marked, in the order they start; the same list until they change. */
    val problems: List<StructureProblem> get() = emptyList()
}
