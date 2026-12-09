package ditto.ide.structure

import ditto.ide.code.rust.RustSyntax
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Rust's structure as rust-analyzer gives VS Code's Outline its document symbols: its own `file_structure`, run in
 * ditto-ide-native on its own parse (modules, structs, unions, enums and their variants, traits, impls, functions and
 * methods, fields, consts, statics, type aliases, macros, extern blocks and `// region:` comments), each nested in the
 * one it lies in, a function's signature as its detail (`fn(&self) -> u32`).
 */
object RustStructure : StructureProvider {
    // SymbolKind's order in ditto-ide-native's file_structure.rs, then an extern block and a region.
    private val kinds = arrayOf(
        StructureKind.CONSTANT, StructureKind.ENUM, StructureKind.FIELD, StructureKind.FUNCTION, StructureKind.IMPL,
        StructureKind.VARIABLE, StructureKind.MACRO, StructureKind.FUNCTION, StructureKind.MODULE, StructureKind.VARIABLE,
        StructureKind.STRUCT, StructureKind.TRAIT, StructureKind.TYPE_ALIAS, StructureKind.STRUCT, StructureKind.ENUM_ENTRY,
        StructureKind.MODULE, StructureKind.REGION,
    )

    override fun structure(text: CharSequence, name: String): List<StructureNode> {
        val source = text.toString()
        val utf8 = source.encodeToByteArray()
        val found = RustSyntax.structure(utf8) ?: return emptyList()
        // Each UTF-8 offset as the text's own (UTF-16) offset.
        val offsets = IntArray(utf8.size + 1)
        var at = 0
        for (i in source.indices) {
            val c = source[i]
            val bytes = when {
                c.code < 0x80 -> 1
                c.code < 0x800 -> 2
                c.isHighSurrogate() -> 4
                c.isLowSurrogate() -> 0
                else -> 3
            }
            // A surrogate pair's four bytes all map to its first unit.
            repeat(bytes) { offsets[at++] = i }
        }
        offsets[at] = source.length
        val buffer = ByteBuffer.wrap(found).order(ByteOrder.LITTLE_ENDIAN)
        fun string(length: Int): String = String(found, buffer.position(), length, Charsets.UTF_8).also { buffer.position(buffer.position() + length) }
        val count = buffer.int
        val parents = IntArray(count)
        val built = arrayOfNulls<Built>(count)
        for (i in 0 until count) {
            parents[i] = buffer.int
            val kind = kinds.getOrElse(buffer.int) { StructureKind.KEY }
            val nameStart = offsets[buffer.int]
            val nameEnd = offsets[buffer.int]
            val start = offsets[buffer.int]
            val end = offsets[buffer.int]
            buffer.int // deprecated: the outline does not mark it.
            val label = string(buffer.int)
            val detail = buffer.int.let { if (it < 0) "" else string(it) }
            built[i] = Built(label, kind, start, end, nameStart, nameEnd, detail)
        }
        val top = ArrayList<Built>()
        for (i in 0 until count) {
            val node = built[i]!!
            if (parents[i] < 0) top += node else built[parents[i]]!!.children += node
        }
        return top.map { it.node() }
    }

    private class Built(val name: String, val kind: StructureKind, val start: Int, val end: Int, val nameStart: Int, val nameEnd: Int, val detail: String) {
        val children = ArrayList<Built>()
        fun node(): StructureNode = StructureNode(name, kind, start, end, nameStart, nameEnd, detail, children.map { it.node() })
    }
}
