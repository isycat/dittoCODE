package ditto.ide.toml

import ditto.ide.toml.TomlSyntax.ArrayValue
import ditto.ide.toml.TomlSyntax.Header
import ditto.ide.toml.TomlSyntax.InlineTable
import ditto.ide.toml.TomlSyntax.KeyPart
import ditto.ide.toml.TomlSyntax.Pair

/**
 * What a TOML document's statements define together: its tables, arrays and values, and every error of the rules that
 * join them (TOML 1.1): a key defined twice, a table defined twice by headers or by a header and dotted keys, an
 * inline table or a static array extended, a dotted key into a table a header defined, and an array of tables
 * opened as a table or a table as one. Each node keeps the key part that defined it, for navigation.
 */
class TomlTables private constructor(val root: Table, val errors: List<TomlError>) {
    sealed class Node {
        /** The key part that defined it; none for the root, an array's items, and tables made on the way to a key. */
        var key: KeyPart? = null
            internal set
    }

    /** A string, a number, a boolean or a date and time; or a value that could not be read ([TomlSyntax.Invalid]), which still defines its key. */
    class Leaf(val value: TomlSyntax.Value) : Node()

    class Table(kind: Kind) : Node() {
        /** How it was defined: [Kind.IMPLICIT] until a header names it. */
        var kind: Kind = kind
            internal set
        val entries = LinkedHashMap<String, Node>()

        /** An inline table, or a table in a static array or inside one: nothing may add to it. */
        var frozen = false
            internal set

        operator fun get(name: String): Node? = entries[name]
    }

    /** An array; [ofTables] where `[[header]]`s make it, and items may be added. */
    class Array(val ofTables: Boolean) : Node() {
        val items = ArrayList<Node>()
    }

    enum class Kind {
        /** Made by a header or a dotted key on the way to a deeper one. */
        IMPLICIT,

        /** Named by a `[header]`. */
        HEADER,

        /** Made by a pair's dotted key. */
        DOTTED,

        /** `{ ... }`. */
        INLINE,

        /** One `[[header]]`'s table. */
        ARRAY_ITEM,
    }

    companion object {
        fun of(syntax: TomlSyntax): TomlTables {
            val errors = ArrayList<TomlError>()
            val root = Table(Kind.HEADER)
            var current = root
            for (statement in syntax.statements) {
                current = when (statement) {
                    is Header -> header(root, statement, errors) ?: Table(Kind.HEADER) // An invalid header's pairs go nowhere.
                    is Pair -> { pair(current, statement, errors); current }
                    // Its pairs belong to no table that came before.
                    is TomlSyntax.BrokenHeader -> Table(Kind.HEADER)
                }
            }
            return TomlTables(root, errors)
        }

        private fun header(root: Table, header: Header, errors: MutableList<TomlError>): Table? {
            val parts = header.key.parts
            var table = root
            for (part in parts.dropLast(1)) {
                table = when (val node = table[part.name]) {
                    null -> Table(Kind.IMPLICIT).also { table.entries[part.name] = it }
                    is Table -> if (node.frozen) return refuse(errors, part, "'${part.name}' is an inline table: nothing can be added to it.") else node
                    is Array -> if (node.ofTables) node.items.last() as Table else return refuse(errors, part, "'${part.name}' is a static array: no table can be added to it.")
                    is Leaf -> return refuse(errors, part, "'${part.name}' is a value, not a table.")
                }
            }
            val last = parts.last()
            val node = table[last.name]
            if (header.array) {
                val array = when (node) {
                    null -> Array(ofTables = true).also { it.key = last; table.entries[last.name] = it }
                    is Array -> if (node.ofTables) node else return refuse(errors, last, "'${header.key}' is a static array: no table can be added to it.")
                    is Table -> return refuse(errors, last, "'${header.key}' is a table, not an array of tables.")
                    is Leaf -> return refuse(errors, last, "'${header.key}' is a value, not an array of tables.")
                }
                return Table(Kind.ARRAY_ITEM).also { it.key = last; array.items += it }
            }
            return when (node) {
                null -> Table(Kind.HEADER).also { it.key = last; table.entries[last.name] = it }
                is Table -> when {
                    node.kind == Kind.IMPLICIT && !node.frozen -> node.also { it.kind = Kind.HEADER; it.key = last }
                    node.kind == Kind.DOTTED -> refuse(errors, last, "Table '${header.key}' is already defined by dotted keys.")
                    node.frozen -> refuse(errors, last, "'${header.key}' is an inline table: nothing can be added to it.")
                    else -> refuse(errors, last, "Table '${header.key}' is defined twice.")
                }
                is Array -> refuse(errors, last, if (node.ofTables) "'${header.key}' is an array of tables: name it with '[[${header.key}]]'." else "'${header.key}' is a static array, not a table.")
                is Leaf -> refuse(errors, last, "'${header.key}' is a value, not a table.")
            }
        }

        private fun pair(into: Table, pair: Pair, errors: MutableList<TomlError>) {
            val parts = pair.key.parts
            var table = into
            for (part in parts.dropLast(1)) {
                table = when (val node = table[part.name]) {
                    null -> Table(Kind.DOTTED).also { it.key = part; table.entries[part.name] = it }
                    is Table -> when {
                        node.frozen -> return refuse(errors, part, "'${part.name}' is an inline table: nothing can be added to it.").let {}
                        node.kind == Kind.DOTTED -> node
                        else -> return refuse(errors, part, "Table '${part.name}' is defined by a header: a dotted key cannot add to it.").let {}
                    }
                    is Array -> return refuse(errors, part, "'${part.name}' is an array: a dotted key cannot add to it.").let {}
                    is Leaf -> return refuse(errors, part, "'${part.name}' is a value, not a table.").let {}
                }
            }
            val last = parts.last()
            if (table[last.name] != null) return refuse(errors, last, "Key '${pair.key}' is defined twice.").let {}
            val node = node(pair.value, errors)
            node.key = last
            table.entries[last.name] = node
        }

        /** A value's node. */
        private fun node(value: TomlSyntax.Value, errors: MutableList<TomlError>): Node = when (value) {
            is InlineTable -> Table(Kind.INLINE).also { table ->
                for (pair in value.pairs) pair(table, pair, errors)
                freeze(table)
            }
            is ArrayValue -> Array(ofTables = false).also { array ->
                for (item in value.items) node(item, errors).let { freeze(it); array.items += it }
            }
            else -> Leaf(value)
        }

        private fun freeze(node: Node) {
            when (node) {
                is Table -> { node.frozen = true; node.entries.values.forEach(::freeze) }
                is Array -> node.items.forEach(::freeze)
                is Leaf -> {}
            }
        }

        private fun refuse(errors: MutableList<TomlError>, part: KeyPart, message: String): Table? {
            errors += TomlError(part.start, part.end, message)
            return null
        }
    }

    /**
     * Streaming table-rule check for [TomlChecks.streamProblems]: checks every rule [TomlTables.of] checks while
     * dropping closed values, arrays, inline tables and earlier `[[header]]` items as statements arrive.
     */
    internal class Stream {
        private sealed class Entry
        private data object Leaf : Entry()
        private data object StaticArray : Entry()
        private data object FrozenTable : Entry()
        private class ArrayOfTables(var last: OpenTable) : Entry()
        private class OpenTable(var kind: Kind) : Entry() {
            val entries = HashMap<String, Entry>()
        }

        val errors = ArrayList<TomlError>()
        private val root = OpenTable(Kind.HEADER)
        private var current = root

        fun feed(statement: TomlSyntax.Statement) {
            current = when (statement) {
                is Header -> header(statement) ?: OpenTable(Kind.HEADER)
                is Pair -> { pair(current, statement, errors); current }
                is TomlSyntax.BrokenHeader -> OpenTable(Kind.HEADER)
            }
        }

        fun hasErrors(table: InlineTable): Boolean {
            val found = ArrayList<TomlError>()
            checkInline(table, found)
            return found.isNotEmpty()
        }

        private fun header(header: Header): OpenTable? {
            val parts = header.key.parts
            var table = root
            for (part in parts.dropLast(1)) {
                table = when (val node = table.entries[part.name]) {
                    null -> OpenTable(Kind.IMPLICIT).also { table.entries[part.name] = it }
                    is OpenTable -> node
                    FrozenTable -> return refuse(errors, part, "'${part.name}' is an inline table: nothing can be added to it.")
                    is ArrayOfTables -> node.last
                    StaticArray -> return refuse(errors, part, "'${part.name}' is a static array: no table can be added to it.")
                    Leaf -> return refuse(errors, part, "'${part.name}' is a value, not a table.")
                }
            }
            val last = parts.last()
            val node = table.entries[last.name]
            if (header.array) {
                return when (node) {
                    null -> OpenTable(Kind.ARRAY_ITEM).also { table.entries[last.name] = ArrayOfTables(it) }
                    is ArrayOfTables -> OpenTable(Kind.ARRAY_ITEM).also { node.last = it }
                    StaticArray -> refuse(errors, last, "'${header.key}' is a static array: no table can be added to it.")
                    is OpenTable, FrozenTable -> refuse(errors, last, "'${header.key}' is a table, not an array of tables.")
                    Leaf -> refuse(errors, last, "'${header.key}' is a value, not an array of tables.")
                }
            }
            return when (node) {
                null -> OpenTable(Kind.HEADER).also { table.entries[last.name] = it }
                is OpenTable -> when (node.kind) {
                    Kind.IMPLICIT -> node.also { it.kind = Kind.HEADER }
                    Kind.DOTTED -> refuse(errors, last, "Table '${header.key}' is already defined by dotted keys.")
                    else -> refuse(errors, last, "Table '${header.key}' is defined twice.")
                }
                FrozenTable -> refuse(errors, last, "'${header.key}' is an inline table: nothing can be added to it.")
                is ArrayOfTables -> refuse(errors, last, "'${header.key}' is an array of tables: name it with '[[${header.key}]]'.")
                StaticArray -> refuse(errors, last, "'${header.key}' is a static array, not a table.")
                Leaf -> refuse(errors, last, "'${header.key}' is a value, not a table.")
            }
        }

        private fun pair(into: OpenTable, pair: Pair, out: MutableList<TomlError>) {
            val parts = pair.key.parts
            var table = into
            for (part in parts.dropLast(1)) {
                table = when (val node = table.entries[part.name]) {
                    null -> OpenTable(Kind.DOTTED).also { table.entries[part.name] = it }
                    is OpenTable -> if (node.kind == Kind.DOTTED) node else return refuse(out, part, "Table '${part.name}' is defined by a header: a dotted key cannot add to it.").let {}
                    FrozenTable -> return refuse(out, part, "'${part.name}' is an inline table: nothing can be added to it.").let {}
                    is ArrayOfTables, StaticArray -> return refuse(out, part, "'${part.name}' is an array: a dotted key cannot add to it.").let {}
                    Leaf -> return refuse(out, part, "'${part.name}' is a value, not a table.").let {}
                }
            }
            val last = parts.last()
            if (table.entries[last.name] != null) return refuse(out, last, "Key '${pair.key}' is defined twice.").let {}
            table.entries[last.name] = entry(pair.value, out)
        }

        private fun entry(value: TomlSyntax.Value, out: MutableList<TomlError>): Entry = when (value) {
            is InlineTable -> { checkInline(value, out); FrozenTable }
            is ArrayValue -> { checkArray(value, out); StaticArray }
            else -> Leaf
        }

        private fun checkInline(table: InlineTable, out: MutableList<TomlError>) {
            val open = OpenTable(Kind.INLINE)
            for (pair in table.pairs) pair(open, pair, out)
        }

        private fun checkArray(array: ArrayValue, out: MutableList<TomlError>) {
            for (item in array.items) when (item) {
                is InlineTable -> checkInline(item, out)
                is ArrayValue -> checkArray(item, out)
                else -> {}
            }
        }

        private fun refuse(out: MutableList<TomlError>, part: KeyPart, message: String): OpenTable? {
            out += TomlError(part.start, part.end, message)
            return null
        }
    }
}
