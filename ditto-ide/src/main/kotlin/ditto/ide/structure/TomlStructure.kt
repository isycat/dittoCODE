package ditto.ide.structure

import ditto.ide.toml.TomlSyntax

/**
 * TOML's structure as Taplo's document symbols give it: the document's tables nested by their keys (`[a.b]` inside
 * `a`, dotted keys too), each array of tables (`[[x]]`) with its tables numbered, and every key with its value's
 * kind, a scalar's value as its detail. A table defined in pieces is one node, where its first piece starts.
 */
object TomlStructure : StructureProvider {
    private const val DETAIL = 40

    override fun structure(text: CharSequence, name: String): List<StructureNode> {
        // None where its tree would not fit the memory checks may take (CheckMemory), as the checks are skipped there.
        if (!ditto.ide.code.CheckMemory.fits(text.length, ditto.ide.code.CheckMemory.TOML)) return emptyList()
        val syntax = TomlSyntax.read(text)
        val root = Table(text, null, StructureKind.FILE, 0, 0)
        var current = root
        for (statement in syntax.statements) {
            when (statement) {
                is TomlSyntax.Header -> {
                    val parts = statement.key.parts
                    var table = root
                    for ((index, part) in parts.withIndex()) {
                        val last = index == parts.lastIndex
                        table = if (last && statement.array) {
                            val array = table.child(part, StructureKind.ARRAY, statement.start)
                            array.end = maxOf(array.end, statement.end)
                            Table(text, array.items.size.toString(), StructureKind.TABLE, statement.start, statement.end, part.start, part.end)
                                .also { array.items += it }
                        } else {
                            table.child(part, StructureKind.TABLE, statement.start).let { it.items.lastOrNull()?.takeIf { _ -> it.kind == StructureKind.ARRAY } ?: it }
                        }
                    }
                    current = table
                }
                // A header half typed: its pairs stay in sight under its text as written.
                is TomlSyntax.BrokenHeader -> current = Table(text, text.subSequence(statement.start, statement.end).toString().trim(), StructureKind.TABLE,
                    statement.start, statement.end, statement.start, statement.end).also { root.items += it }
                is TomlSyntax.Pair -> current.pair(statement)
            }
            current.end = maxOf(current.end, statement.end)
        }
        return root.nodes().map(::reach)
    }

    /** Each node's range reaches over those inside it: an implicit `a` of `[a.b]`, an array of tables over its last one. */
    private fun reach(node: StructureNode): StructureNode {
        if (node.children.isEmpty()) return node
        val children = node.children.map(::reach)
        val start = minOf(node.start, children.minOf { it.start })
        val end = maxOf(node.end, children.maxOf { it.end })
        return StructureNode(node.name, node.kind, start, end, node.nameStart, node.nameEnd, node.detail, children)
    }

    /** A table or array being built: its children by key, in the order they came. */
    private class Table(
        val text: CharSequence, val name: String?, val kind: StructureKind, val start: Int, var end: Int,
        val nameStart: Int = start, val nameEnd: Int = nameStart, val detail: String = "",
    ) {
        val keys = LinkedHashMap<String, Table>()
        val items = ArrayList<Table>()

        fun child(part: TomlSyntax.KeyPart, kind: StructureKind, from: Int, detail: String = ""): Table =
            keys.getOrPut(part.name) { Table(text, part.name, kind, from, from, part.start, part.end, detail) }

        fun pair(pair: TomlSyntax.Pair) {
            var table = this
            val parts = pair.key.parts
            for (part in parts.dropLast(1)) table = table.child(part, StructureKind.TABLE, pair.start).also { it.end = maxOf(it.end, pair.end) }
            val part = parts.last()
            val value = pair.value
            val node = table.child(part, kindOf(value), pair.start, detailOf(text, value))
            node.end = maxOf(node.end, pair.end)
            node.value(value)
        }

        fun value(value: TomlSyntax.Value) {
            when (value) {
                is TomlSyntax.InlineTable -> value.pairs.forEach { pair(it) }
                is TomlSyntax.ArrayValue -> value.items.forEachIndexed { index, item ->
                    if (item is TomlSyntax.InlineTable || item is TomlSyntax.ArrayValue) {
                        items += Table(text, index.toString(), kindOf(item), item.start, item.end, item.start, item.start + 1).also { it.value(item) }
                    }
                }
                else -> {}
            }
        }

        fun nodes(): List<StructureNode> = (keys.values + items).map {
            StructureNode(it.name.orEmpty(), it.kind, it.start, it.end, it.nameStart, it.nameEnd, it.detail, it.nodes())
        }
    }

    private fun kindOf(value: TomlSyntax.Value): StructureKind = when (value) {
        is TomlSyntax.StringValue, is TomlSyntax.DateTimeValue -> StructureKind.STRING
        is TomlSyntax.IntegerValue, is TomlSyntax.FloatValue -> StructureKind.NUMBER
        is TomlSyntax.BoolValue -> StructureKind.BOOLEAN
        is TomlSyntax.ArrayValue -> StructureKind.ARRAY
        is TomlSyntax.InlineTable -> StructureKind.TABLE
        is TomlSyntax.Invalid -> StructureKind.KEY
    }

    /** A scalar's text as written, on one line. */
    private fun detailOf(text: CharSequence, value: TomlSyntax.Value): String {
        val shown = when (value) {
            is TomlSyntax.StringValue, is TomlSyntax.DateTimeValue, is TomlSyntax.IntegerValue, is TomlSyntax.FloatValue,
            is TomlSyntax.BoolValue -> text.subSequence(value.start, value.end).toString().lineSequence().joinToString(" ⏎ ")
            else -> return ""
        }
        return if (shown.length > DETAIL) shown.take(DETAIL - 1) + "…" else shown
    }
}
